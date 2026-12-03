package com.mtolba.printerhubpro.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.17/§51.28: the vendor and non-printer tokens come from the text the scan actually read,
 * and a contradiction names the token it saw instead of saying "something disagreed".
 *
 * The identity text below is written out by hand, so the expected tokens are literals and not
 * values the code under test produced.
 */
class TokenEvidenceTest {

    private fun signals(
        title: String = "",
        server: String = "",
        body: String = "",
        sysDescr: String = "",
        model: String = "",
        ssdpModel: String = "",
        host: String = ""
    ): FingerprintSignals = DiscoveryFingerprint.signalsFromProbe(
        ip = "192.168.1.42",
        observedAtMs = 1_700_000_000_000L,
        openPorts = listOf(80, 631),
        httpAnswered = title.isNotBlank() || server.isNotBlank() || body.isNotBlank(),
        web80 = title.isNotBlank() || server.isNotBlank() || body.isNotBlank(),
        web443 = false,
        snmpAnswered = sysDescr.isNotBlank(),
        protocol = "",
        protocolConfidence = 0,
        protocolBanner = "",
        httpTitle = title,
        httpServer = server,
        httpBody = body,
        snmpSysDescr = sysDescr,
        snmpModel = model,
        snmpPrinterName = "",
        macAddress = "",
        macVendor = "",
        mdnsServiceType = "",
        mdnsTxtRecords = emptyList(),
        reverseDnsName = host,
        ssdpModelName = ssdpModel
    )

    @Test
    fun theVendorWordsThatAppearedAreNamed() {
        val tokens = signals(title = "HP LaserJet M404dn").vendorTokens
        assertTrue(tokens.contains("laserjet"))
        assertTrue(tokens.any { it.trim() == "hp" })
    }

    @Test
    fun aVendorNameFromSsdpCountsToo() {
        assertTrue(signals(ssdpModel = "Brother HL-L2350DW").vendorTokens.contains("brother"))
    }

    @Test
    fun aNonPrinterTokenIsNamedFromTheSameText() {
        assertTrue(signals(title = "Network Camera 4K").nonPrinterTokens.contains("camera"))
        assertTrue(signals(title = "Network Camera 4K").vendorTokens.isEmpty())
    }

    @Test
    fun textWithNoMarkersProducesNoTokens() {
        val plain = signals(title = "device 1234")
        assertTrue(plain.vendorTokens.isEmpty())
        assertTrue(plain.nonPrinterTokens.isEmpty())
    }

    @Test
    fun theContradictionNamesTheTokenAndThePrinterSideThatDisagrees() {
        val verdict = DiscoveryFingerprint.evaluate(
            signals(title = "Brother HL-L2350DW", body = "this device is also a network camera")
        )
        assertTrue(verdict.contradictions.any { it.contains("camera") })
        assertTrue(verdict.contradictions.any { it.contains("vendor token") })
        assertFalse(verdict.contradictions.any { it.contains("instead of a printer") })
    }
}
