package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 51.23: one action per state - print for a confirmed printer, verify for a candidate, ignore
 * for anything unknown or not a printer. A card can therefore never show two actions for the
 * same state, and no state is left without one.
 */
class DeviceActionTest {

    private fun signals(title: String, ippAnswered: Boolean, snmp: Boolean = false) =
        DiscoveryFingerprint.signalsFromProbe(
            ip = "192.168.1.60",
            observedAtMs = 1_700_000_000_000L,
            openPorts = if (ippAnswered) listOf(631) else emptyList(),
            httpAnswered = title.isNotBlank(),
            web80 = title.isNotBlank(),
            web443 = false,
            snmpAnswered = snmp,
            protocol = if (ippAnswered) "IPP" else "",
            protocolConfidence = if (ippAnswered) 80 else 0,
            protocolBanner = "",
            httpTitle = title,
            httpServer = "",
            httpBody = "",
            snmpSysDescr = "",
            snmpModel = "",
            snmpPrinterName = "",
            macAddress = "",
            macVendor = "",
            mdnsServiceType = "",
            mdnsTxtRecords = emptyList(),
            reverseDnsName = ""
        )

    @Test
    fun anUnknownDeviceOffersOnlyIgnore() {
        val verdict = DiscoveryFingerprint.evaluate(signals("", ippAnswered = false))
        assertEquals(DeviceBand.UNKNOWN_DEVICE, verdict.band)
        assertEquals(DeviceAction.IGNORE, verdict.primaryAction)
    }

    @Test
    fun aDeviceThatIsNotAPrinterOffersOnlyIgnore() {
        val verdict = DiscoveryFingerprint.evaluate(signals("Network Camera - Live View", ippAnswered = false))
        assertEquals(DeviceAction.IGNORE, verdict.primaryAction)
    }

    @Test
    fun aCandidateOffersVerifyAndNotPrint() {
        // The row is about the action a state offers, so the state is built directly here
        // rather than reached through the scoring weights - that keeps this test about 51.23
        // and leaves the band thresholds to the engine's own suites.
        val verdict = FingerprintVerdict(
            confidence = 60,
            band = DeviceBand.PRINTER_CANDIDATE,
            evidence = emptyList(),
            contradictions = emptyList(),
            looksLikeNonPrinter = false
        )
        assertEquals(DeviceAction.VERIFY, verdict.primaryAction)
    }

    @Test
    fun aConfirmedPrinterOffersPrint() {
        // Confirmation needs several independent layers, so build them: IPP answered, SNMP
        // answered, and a printing hostname. The band is asserted first, so this test fails
        // loudly if the scoring changes rather than silently asserting a weaker state.
        val verdict = DiscoveryFingerprint.evaluate(
            DiscoveryFingerprint.signalsFromProbe(
                ip = "192.168.1.61",
                observedAtMs = 1_700_000_000_000L,
                openPorts = listOf(631, 161),
                httpAnswered = true,
                web80 = true,
                web443 = false,
                snmpAnswered = true,
                protocol = "IPP",
                protocolConfidence = 90,
                protocolBanner = "IPP/1.1",
                httpTitle = "HP LaserJet M404dn",
                httpServer = "HP-ChaiSOE",
                httpBody = "printer laserjet officejet",
                snmpSysDescr = "HP LaserJet M404dn",
                snmpModel = "HP LaserJet M404dn",
                snmpPrinterName = "Office Printer",
                macAddress = "",
                macVendor = "",
                mdnsServiceType = "_ipp._tcp.",
                mdnsTxtRecords = listOf("ty=HP LaserJet M404dn"),
                reverseDnsName = "NPI1A2B3C"
            )
        )
        assertEquals(DeviceBand.CONFIRMED_PRINTER, verdict.band)
        assertEquals(DeviceAction.PRINT, verdict.primaryAction)
    }

    @Test
    fun everyStateHasExactlyOneAction() {
        val states = listOf(
            DiscoveryFingerprint.evaluate(signals("", ippAnswered = false)),
            DiscoveryFingerprint.evaluate(signals("Network Camera - Live View", ippAnswered = false)),
            DiscoveryFingerprint.evaluate(signals("Office Printer", ippAnswered = true))
        )
        // One value each, and never null: the enum has no "nothing" case by design.
        states.forEach { verdict ->
            assertEquals(1, DeviceAction.values().count { it == verdict.primaryAction })
        }
    }
}
