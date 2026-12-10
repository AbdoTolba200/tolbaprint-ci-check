package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test

/**
 * The Kotlin half of mDNS after the move: the bridge's JSON in both directions and the mapping
 * from what the engine concluded into a PrinterDevice. The decisions themselves (types, dedupe,
 * order, merge, flags, guess, path, TXT string) are asserted in Rust,
 * `native/printer_core/tests/mdns_wire.rs`.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green), the applier's job, which shows this class
 * passing. Each test says what it would catch.
 */
class MdnsMappingTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    /** Catches a field renamed on one side of the bridge: the Rust names are the contract. */
    @Test
    fun theBridgeReadsTheEnginesServiceJson() {
        val json = """[{"serviceName":"HP Deskjet 2700","hostAddress":"192.168.1.77","port":631,
            "serviceTypes":["_ipp._tcp.","_pdl-datastream._tcp."],"ipp":true,"raw":true,"lpd":false,"web":false,
            "printsDocuments":true,"protocolGuess":"IPP","endpointPath":"/ipp/print",
            "txtRecords":"rp=/ipp/print","summary":"IPP + RAW (mDNS)","deviceKind":"Printer candidate"}]"""
        val service = RustNetBridge.parseMdnsServices(json).single()
        assertEquals("HP Deskjet 2700", service.serviceName)
        assertEquals(631, service.port)
        assertEquals(listOf("_ipp._tcp.", "_pdl-datastream._tcp."), service.serviceTypes)
        assertTrue(service.ipp && service.raw)
        assertEquals("IPP", service.protocolGuess)
        assertEquals("/ipp/print", service.endpointPath)
        assertEquals("rp=/ipp/print", service.txtRecords)
        assertEquals("Printer candidate", service.deviceKind)
    }

    /** Catches a plan field dropped or renamed: a zero window would end discovery at once. */
    @Test
    fun theBridgeReadsTheEnginesPlan() {
        val plan = RustNetBridge.parseMdnsPlan(
            """{"budgetMs":4000,"discoveryWindowMs":2000,"resolveBudgetMs":2000,"resolveAttemptMs":1200,
               "serviceTypes":["_ipp._tcp.","_uscan._tcp."]}"""
        )
        assertEquals(2000, plan.discoveryWindowMs)
        assertEquals(2000, plan.resolveBudgetMs)
        assertEquals(1200, plan.resolveAttemptMs)
        assertEquals(listOf("_ipp._tcp.", "_uscan._tcp."), plan.serviceTypes)
    }

    /**
     * Catches the attribute order or pair shape changing on the way to the engine: the engine
     * reads `txt` as [key, value] pairs in the platform's order, and its merge is first-wins.
     */
    @Test
    fun aResolvedServiceGoesToTheEngineWithItsAttributesAsOrderedPairs() {
        val json = org.json.JSONObject(
            RustNetBridge.mdnsResolvedJson(
                serviceName = "P",
                serviceType = "_ipp._tcp.",
                hostAddress = "10.0.0.1",
                port = 631,
                txt = listOf("rp" to "ipp/print", "ty" to "X"),
                // The interface the answer arrived on travels with the record; this case now
                // proves it reaches the engine instead of being dropped on the way.
                interfaceAddress = "10.0.2.15"
            )
        )
        assertEquals("P", json.getString("serviceName"))
        assertEquals(631, json.getInt("port"))
        assertEquals("10.0.2.15", json.getString("interfaceAddress"))
        val txt = json.getJSONArray("txt")
        assertEquals("rp", txt.getJSONArray(0).getString(0))
        assertEquals("ipp/print", txt.getJSONArray(0).getString(1))
        assertEquals("ty", txt.getJSONArray(1).getString(0))
    }

    /** Catches the mapper dropping an engine conclusion, or discovery claiming online state. */
    @Test
    fun printerDeviceCarriesTheEnginesConclusionsAndKeepsTruthUnknown() {
        val device = MdnsParsing.toPrinterDevice(
            RustNetBridge.MdnsService(
                serviceName = "HP Deskjet 2700",
                hostAddress = "192.168.1.77",
                port = 631,
                serviceTypes = listOf("_ipp._tcp."),
                ipp = true,
                printsDocuments = true,
                protocolGuess = "IPP",
                endpointPath = "/ipp/print",
                txtRecords = "note=مكتب;rp=/ipp/print;ty=HP Deskjet 2700",
                summary = "IPP (mDNS)",
                deviceKind = "Printer candidate",
                // The record always says which interface it arrived on; the mapper is not allowed
                // to leave it out now that the field has no default.
                interfaceAddress = "10.0.2.15"
            )
        )
        assertEquals("HP Deskjet 2700", device.name)
        assertEquals("HP Deskjet 2700", device.mdnsName)
        assertEquals("MDNS: HP Deskjet 2700", device.customName)
        assertEquals("192.168.1.77", device.ip)
        assertEquals("192.168.1.77", device.endpointHost)
        assertEquals(631, device.endpointPort)
        assertEquals("/ipp/print", device.endpointPath)
        assertEquals("_ipp._tcp.", device.endpointServiceType)
        assertEquals("IPP", device.endpointProtocolGuess)
        assertEquals("note=مكتب;rp=/ipp/print;ty=HP Deskjet 2700", device.endpointTxtRecords)
        assertEquals("IPP (mDNS)", device.serviceSummary)
        assertEquals("Printer candidate", device.deviceKind)
        assertEquals("MDNS", device.discoveryChannels)
        assertEquals("شبكة", device.connectionType)
        assertEquals("192.168.1.77:631/ipp/print", device.connectionAddress)
        assertTrue(device.ippSupported)
        assertFalse(device.rawSupported)
        assertFalse(device.webSupported)
        assertEquals(ReachabilityTruth.UNKNOWN.name, device.reachabilityTruth)
        assertEquals(PrinterOnlineState.UNKNOWN.name, device.onlineTruth)
    }

    /** Catches a scanner being given a print flag by the mapper. */
    @Test
    fun aScannerOnlyServiceMapsToAScannerCandidateWithoutPrintClaims() {
        val device = MdnsParsing.toPrinterDevice(
            RustNetBridge.MdnsService(
                serviceName = "Scan Only",
                hostAddress = "192.168.1.90",
                port = 80,
                serviceTypes = listOf("_uscan._tcp."),
                interfaceAddress = "",
                summary = "Scanner (mDNS)",
                deviceKind = "Scanner candidate"
            )
        )
        assertFalse(device.ippSupported || device.rawSupported || device.lpdSupported || device.webSupported)
        assertEquals("Scanner candidate", device.deviceKind)
        assertEquals("", device.endpointProtocolGuess)
    }

    /**
     * Catches an unloaded engine reading as "no printers found". The Rust library is not loaded in
     * a JVM unit test, so this is exactly the engine-unavailable case: it must throw, not return
     * an empty list.
     */
    @Test
    fun anUnloadedEngineMakesTheChannelFailLoudly() {
        // The engine is present in this lane now, so the absence is set rather than assumed.
        RustNetBridge.runtimeLoadedOverrideForTest = false
        try {
            listOf<() -> Unit>(
                { RustNetBridge.requireEngine("mDNS") },
                { RustNetBridge.mdnsBegin() },
                { RustNetBridge.mdnsPlan(4000) }
            ).forEach { call ->
                try {
                    call()
                    fail("an unloaded engine must throw DiscoveryChannelUnavailable")
                } catch (expected: DiscoveryChannelUnavailable) {
                    assertTrue(expected.message.orEmpty().contains("did not run"))
                }
            }
        } finally {
            RustNetBridge.runtimeLoadedOverrideForTest = null
        }
    }
}
