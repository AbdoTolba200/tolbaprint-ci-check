package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic tests for the NsdManager-based mDNS discovery channel
 * (no Android framework, no Robolectric needed): TXT attribute serialization,
 * "rp" endpoint-path rules, service-type-to-protocol mapping and cross-type
 * merging by service name.
 *
 * Explicit limit: the NsdManager itself (discoverServices / resolveService callbacks,
 * timeouts on a live network) CANNOT be unit-tested without instrumentation on a real
 * device or emulator — these tests cover only the pure parsing/merging/building layer
 * in MdnsParsing. No faked Android behavior here.
 */
class MdnsParsingTest {

    // ---- txtRecordsJson ----

    @Test
    fun txtAttributesSerializeAsKvPairs() {
        val json = MdnsParsing.txtRecordsJson(
            linkedMapOf(
                "rp" to "/ipp/print",
                "ty" to "HP LaserJet",
                "qtotal" to "1",
                "note" to "المكتب"
            )
        )
        // Keys sorted for deterministic output.
        assertEquals("note=المكتب;qtotal=1;rp=/ipp/print;ty=HP LaserJet", json)
    }

    @Test
    fun emptyTxtAttributesProduceEmptyString() {
        assertEquals("", MdnsParsing.txtRecordsJson(emptyMap()))
    }

    // ---- endpointPathFor (rp -> path rules) ----

    @Test
    fun absentRyieldsNoPathGuess() {
        assertEquals("", MdnsParsing.endpointPathFor(listOf("_ipp._tcp."), null))
        assertEquals("", MdnsParsing.endpointPathFor(listOf("_ipp._tcp."), "   "))
    }

    @Test
    fun absoluteRpIsUsedAsIs() {
        assertEquals("/ipp/print", MdnsParsing.endpointPathFor(listOf("_ipp._tcp."), "/ipp/print"))
        assertEquals("/custom/queue", MdnsParsing.endpointPathFor(listOf("_printer._tcp."), "/custom/queue"))
    }

    @Test
    fun relativeRpGetsIppPrintGuessForIppTypes() {
        assertEquals("/ipp/print", MdnsParsing.endpointPathFor(listOf("_ipp._tcp."), "ipp/print"))
        assertEquals("/ipp/print", MdnsParsing.endpointPathFor(listOf("_ipps._tcp."), "print"))
    }

    @Test
    fun relativeRpOnNonIppTypesIsNormalizedWithLeadingSlash() {
        assertEquals("/print", MdnsParsing.endpointPathFor(listOf("_printer._tcp."), "print"))
        assertEquals("/queue", MdnsParsing.endpointPathFor(emptyList(), "queue"))
    }

    // ---- service type -> protocol flags (strictly from answered types) ----

    @Test
    fun ippTypeClaimsOnlyIppSupport() {
        val flags = MdnsParsing.protocolFlagsFor(listOf("_ipp._tcp."))
        assertTrue(flags.ippSupported)
        assertFalse(flags.rawSupported)
        assertFalse(flags.lpdSupported)
        assertFalse(flags.webSupported)
        assertTrue(flags.printsDocuments)
    }

    @Test
    fun pdlDatastreamTypeClaimsOnlyRawSupport() {
        val flags = MdnsParsing.protocolFlagsFor(listOf("_pdl-datastream._tcp."))
        assertTrue(flags.rawSupported)
        assertFalse(flags.ippSupported)
        assertFalse(flags.lpdSupported)
        assertTrue(flags.printsDocuments)
    }

    @Test
    fun printerAdvertisingBothTypesGetsBothFlags() {
        val flags = MdnsParsing.protocolFlagsFor(listOf("_ipp._tcp.", "_pdl-datastream._tcp."))
        assertTrue(flags.ippSupported)
        assertTrue(flags.rawSupported)
        assertTrue(flags.printsDocuments)
    }

    @Test
    fun scannerTypesNeverClaimPrintingSupport() {
        val scanner = MdnsParsing.protocolFlagsFor(listOf("_scanner._tcp."))
        val uscan = MdnsParsing.protocolFlagsFor(listOf("_uscan._tcp."))
        listOf(scanner, uscan).forEach { flags ->
            assertFalse(flags.ippSupported)
            assertFalse(flags.rawSupported)
            assertFalse(flags.lpdSupported)
            assertFalse(flags.webSupported)
            assertFalse(flags.printsDocuments)
        }
    }

    @Test
    fun webSupportIsNeverClaimedFromMdnsTypes() {
        // No HTTP service type is queried in this channel; a web UI must be confirmed by
        // a real probe, never assumed from mDNS.
        assertFalse(MdnsParsing.protocolFlagsFor(MdnsParsing.PRINT_SERVICE_TYPES).webSupported)
    }

    // ---- protocol guess ----

    @Test
    fun protocolGuessFollowsTypePriority() {
        assertEquals("IPP", MdnsParsing.protocolGuessFor(listOf("_ipp._tcp.")))
        assertEquals("IPPS", MdnsParsing.protocolGuessFor(listOf("_ipps._tcp.")))
        assertEquals("RAW", MdnsParsing.protocolGuessFor(listOf("_pdl-datastream._tcp.")))
        assertEquals("LEGACY", MdnsParsing.protocolGuessFor(listOf("_printer._tcp.")))
        assertEquals("", MdnsParsing.protocolGuessFor(listOf("_scanner._tcp.")))
    }

    @Test
    fun ippsWinsOverIppWhenBothAnswered() {
        assertEquals("IPPS", MdnsParsing.protocolGuessFor(listOf("_ipp._tcp.", "_ipps._tcp.")))
    }

    // ---- service-name merging across types ----

    @Test
    fun sameServiceNameAcrossTypesMergesFlagsAndTypes() {
        val merged = MdnsParsing.mergeByServiceName(
            listOf(
                MdnsResolvedService(
                    serviceName = "Office Printer",
                    serviceType = "_ipp._tcp.",
                    hostAddress = "192.168.1.50",
                    port = 631,
                    txtAttributes = mapOf("rp" to "ipp/print", "ty" to "Office Printer")
                ),
                MdnsResolvedService(
                    serviceName = "Office Printer",
                    serviceType = "_pdl-datastream._tcp.",
                    hostAddress = "192.168.1.50",
                    port = 9100,
                    txtAttributes = mapOf("qtotal" to "1")
                )
            )
        )
        assertEquals(1, merged.size)
        val printer = merged.single()
        val flags = MdnsParsing.protocolFlagsFor(printer.serviceTypes)
        assertTrue(flags.ippSupported)
        assertTrue(flags.rawSupported)
        assertEquals(listOf("_ipp._tcp.", "_pdl-datastream._tcp."), printer.serviceTypes)
        assertEquals("192.168.1.50", printer.hostAddress)
        assertEquals(631, printer.port)
        assertEquals("ipp/print", printer.txtAttributes["rp"])
        assertEquals("1", printer.txtAttributes["qtotal"])
    }

    @Test
    fun distinctServiceNamesStayDistinctEntries() {
        val merged = MdnsParsing.mergeByServiceName(
            listOf(
                MdnsResolvedService(serviceName = "A", serviceType = "_ipp._tcp.", hostAddress = "10.0.0.2", port = 631),
                MdnsResolvedService(serviceName = "B", serviceType = "_pdl-datastream._tcp.", hostAddress = "10.0.0.3", port = 9100)
            )
        )
        assertEquals(2, merged.size)
        assertEquals(listOf("A", "B"), merged.map { it.serviceName })
    }

    @Test
    fun blankHostEntriesDoNotOverrideResolvedHost() {
        val merged = MdnsParsing.mergeByServiceName(
            listOf(
                MdnsResolvedService(serviceName = "X", serviceType = "_ipp._tcp.", hostAddress = "", port = 0),
                MdnsResolvedService(serviceName = "X", serviceType = "_ipps._tcp.", hostAddress = "10.0.0.9", port = 443)
            )
        )
        assertEquals("10.0.0.9", merged.single().hostAddress)
        assertEquals(443, merged.single().port)
    }

    // ---- no-results path (pure part of the timeout behavior) ----

    @Test
    fun noResolvedServicesYieldsEmptyMergedList() {
        // Mirrors the "hard timeout elapsed, nothing answered" path: the NsdManager side
        // returns an empty resolved list, merging an empty list must yield empty output.
        assertTrue(MdnsParsing.mergeByServiceName(emptyList()).isEmpty())
    }

    // ---- PrinterDevice construction (honesty rules) ----

    @Test
    fun printerDeviceCarriesMdnsIdentityAndKeepsTruthUnknown() {
        val merged = MdnsParsing.mergeByServiceName(
            listOf(
                MdnsResolvedService(
                    serviceName = "HP Deskjet 2700",
                    serviceType = "_ipp._tcp.",
                    hostAddress = "192.168.1.77",
                    port = 631,
                    txtAttributes = mapOf("rp" to "/ipp/print", "ty" to "HP Deskjet 2700", "note" to "مكتب")
                )
            )
        ).single()
        val device = MdnsParsing.toPrinterDevice(merged)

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
        assertEquals("MDNS", device.discoveryChannels)
        assertEquals("شبكة", device.connectionType)
        assertEquals("192.168.1.77:631/ipp/print", device.connectionAddress)
        assertTrue(device.ippSupported)
        assertFalse(device.rawSupported)
        assertFalse(device.webSupported)
        // Discovery is NOT confirmation: truth must stay UNKNOWN until a real probe runs.
        assertEquals(ReachabilityTruth.UNKNOWN.name, device.reachabilityTruth)
        assertEquals(PrinterOnlineState.UNKNOWN.name, device.onlineTruth)
    }

    @Test
    fun scannerOnlyServiceBuildsScannerCandidateWithoutPrintClaims() {
        val merged = MdnsParsing.mergeByServiceName(
            listOf(
                MdnsResolvedService(
                    serviceName = "Scan Only",
                    serviceType = "_uscan._tcp.",
                    hostAddress = "192.168.1.90",
                    port = 80,
                    txtAttributes = mapOf("pdl" to "application/pdf")
                )
            )
        ).single()
        val device = MdnsParsing.toPrinterDevice(merged)
        assertFalse(device.ippSupported)
        assertFalse(device.rawSupported)
        assertFalse(device.lpdSupported)
        assertFalse(device.webSupported)
        assertEquals("Scanner candidate", device.deviceKind)
        assertEquals("", device.endpointProtocolGuess)
    }

    // ---- normalizeServiceType ----

    @Test
    fun serviceTypeNormalizationIsCaseInsensitiveWithTrailingDot() {
        assertEquals("_ipp._tcp.", MdnsParsing.normalizeServiceType("_IPP._TCP"))
        assertEquals("_ipp._tcp.", MdnsParsing.normalizeServiceType(" _ipp._tcp. "))
        assertEquals("", MdnsParsing.normalizeServiceType("   "))
    }
}
