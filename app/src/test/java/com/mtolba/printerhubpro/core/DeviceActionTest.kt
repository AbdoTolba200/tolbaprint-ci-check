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

}
