package com.mtolba.printerhubpro.core

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.17: when a strong printer signal and a signal pointing at something else both exist, both
 * are shown. The score drops, and neither side is silently chosen. The expected words are the
 * spec's own - the conflicting claim and the printer claim - not strings the engine invented.
 */
class ContradictionTest {

    private fun signals(httpTitle: String, ippAnswered: Boolean) =
        DiscoveryFingerprint.signalsFromProbe(
            ip = "192.168.1.40",
            observedAtMs = 1_700_000_000_000L,
            openPorts = if (ippAnswered) listOf(631) else emptyList(),
            httpAnswered = httpTitle.isNotBlank(),
            web80 = httpTitle.isNotBlank(),
            web443 = false,
            snmpAnswered = false,
            protocol = if (ippAnswered) "IPP" else "",
            protocolConfidence = if (ippAnswered) 80 else 0,
            protocolBanner = "",
            httpTitle = httpTitle,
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
    fun bothSidesOfAContradictionAreNamed() {
        val verdict = DiscoveryFingerprint.evaluate(signals("Network Camera - Live View", ippAnswered = true))
        assertTrue("the contradiction must be recorded", verdict.contradictions.isNotEmpty())
        val line = verdict.contradictions.first()
        assertTrue("the non-printer side must be named: $line", line.contains("camera"))
        assertTrue("the printer side must be named too: $line", line.contains("IPP attributes answered"))
    }

    @Test
    fun aContradictionWithNoPrinterSideSaysSoPlainly() {
        val verdict = DiscoveryFingerprint.evaluate(signals("Network Camera - Live View", ippAnswered = false))
        assertTrue(verdict.contradictions.isNotEmpty())
        val line = verdict.contradictions.first()
        assertTrue("the non-printer side must be named: $line", line.contains("camera"))
        assertTrue("with nothing on the printer side the line says that: $line", line.contains("nothing on the printer side answered"))
    }

    @Test
    fun theScoreDropsWhenBothSidesDisagree() {
        val withConflict = DiscoveryFingerprint.evaluate(signals("Network Camera - Live View", ippAnswered = true))
        val clean = DiscoveryFingerprint.evaluate(signals("Office Printer", ippAnswered = true))
        assertTrue(
            "a contradiction must cost confidence, not be ignored (51.17)",
            withConflict.confidence < clean.confidence
        )
    }
}
