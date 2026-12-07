package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Spec §51 rules, exercised on the pure evaluation layer (no sockets, no Android):
 * confidence bands (§51.14-§51.16), the "never one signal" rule (§51.2), evidence
 * retention (§51.3), contradiction handling (§51.17) and the two worked examples the
 * spec spells out (§51.27 port-prior + printer MAC, §51.28 non-printer).
 */
class DiscoveryFingerprintTest {

    private val at = 1_764_000_000_000L

}
/**
 * The probe-to-signal mapping (§51.5/§51.6) and the profile round-trip (§51.3) that the
 * LAN scan depends on. Kept next to the rules they feed so they run on the JVM.
 */
class DiscoveryFingerprintSignalsTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private val at = 1_764_000_000_000L

    private fun probeSignals(
        protocol: String = "",
        confidence: Int = 0,
        banner: String = "",
        httpAnswered: Boolean = false,
        web80: Boolean = true,
        snmpAnswered: Boolean = false,
        body: String = "",
        txt: List<String> = emptyList()
    ) = DiscoveryFingerprint.signalsFromProbe(
        ip = "192.168.1.10",
        observedAtMs = at,
        openPorts = listOf(631, 9100, 80),
        httpAnswered = httpAnswered,
        web80 = web80,
        web443 = false,
        snmpAnswered = snmpAnswered,
        protocol = protocol,
        protocolConfidence = confidence,
        protocolBanner = banner,
        httpTitle = "",
        httpServer = "",
        httpBody = body,
        snmpSysDescr = "",
        snmpModel = "",
        snmpPrinterName = "",
        macAddress = "",
        macVendor = "",
        mdnsServiceType = "",
        mdnsTxtRecords = txt,
        reverseDnsName = ""
    )

    @Test
    fun aProtocolWordIsNotProtocolEvidence() {
        // What this pins now: a protocol word and a confidence are not evidence, at any confidence.
        // Doc 12 step 3 moved the classification into Rust and removed "protocol" and
        // "protocolConfidence" from the request entirely (DiscoveryFingerprint.kt:279-281 builds it),
        // so the engine reads only the answer the probe actually decoded for a port, noted by host
        // and port during an open scan (fingerprint.rs:529-543, fingerprint_bridge.rs:72-90).
        // The assertion this replaces - ippAttributesAnswered true for protocol "ipp" at confidence
        // 92 - was the pre-port Kotlin rule (strongProtocol && proto.contains("ipp")), which §51.5's
        // "response pattern" does not support: an open port has proved nothing about what it says.
        // It could never be true again under this engine, so it is pinned the other way. The 41 case
        // that used to be its own test is folded in here: it passed only because no answers existed
        // at all, not because 41 sat below a bar that no longer exists.
        for (confidence in listOf(0, 41, 60, 92, 100)) {
            val signals = probeSignals(protocol = "ipp", confidence = confidence)
            assertFalse("confidence $confidence is not evidence", signals.ippAttributesAnswered)
            assertFalse(signals.lpdAcked)
            assertFalse(signals.rawGreetingHasPjl)
        }
    }

    @Test
    fun aRawCandidateLabelIsNotAGrabbedBanner() {
        // What this pins now: §51.6 asks for a banner that was grabbed - a Banner answer carrying a
        // PJL marker (fingerprint.rs:543) - not for a label saying the port looks like a raw
        // candidate. The banner text still reaches the engine, as serviceBanner, and that is the
        // point: text alone is not enough without the answer kind behind it.
        // The assertion this replaces - rawGreetingHasPjl true for "raw-jetdirect-candidate" at
        // confidence 85 - was the pre-port Kotlin rule (strongProtocol && proto.contains("raw") &&
        // banner contains "pjl"), and it can never be true again now that protocol and
        // protocolConfidence are not in the request.
        val signals = probeSignals(
            protocol = "raw-jetdirect-candidate",
            confidence = 85,
            banner = "@PJL INFO ID\r\nHP LaserJet"
        )
        assertFalse(signals.rawGreetingHasPjl)
    }

    @Test
    fun httpAnswerMarksThePortThatAnswered() {
        val signals = probeSignals(httpAnswered = true, web80 = true, snmpAnswered = true)
        assertTrue(signals.respondingPorts.contains(80))
        assertTrue(signals.respondingPorts.contains(161))
        assertFalse(signals.respondingPorts.contains(9100))
    }

    @Test
    fun printerWordingInTheBodyIsDetected() {
        assertTrue(probeSignals(body = "Welcome to the LaserJet web console").httpBodyHasPrinterKeywords)
        assertFalse(probeSignals(body = "Welcome to your new router").httpBodyHasPrinterKeywords)
    }

    @Test
    fun mdnsTxtCarriesTheModel() {
        val signals = probeSignals(txt = listOf("rp=/ipp/print", "ty=HP LaserJet M404dn"))
        assertEquals("HP LaserJet M404dn", signals.mdnsTxtModel)
    }

    private fun verified(stored: String, protocol: String, port: Int, proven: Boolean = true, atMs: Long = at + 5_000) =
        DiscoveryFingerprint.applyVerification(
            stored,
            DiscoveryFingerprint.VerificationAnswer(port = port, answered = proven, proven = proven, protocol = protocol),
            atMs
        )


    private fun macOnly(vendor: String = "HP", at0: Long = at) = DiscoveryFingerprint.evidenceJson(
        DiscoveryFingerprint.evaluate(
            FingerprintSignals(ip = "192.168.1.60", observedAtMs = at0, macVendor = vendor, macAddress = "3C:52:82:11:22:33")
        )
    )

    private fun verifiedOnce(json: String, protocol: String = "IPP", port: Int = 631) =
        DiscoveryFingerprint.applyVerification(
            json,
            DiscoveryFingerprint.VerificationAnswer(port = port, answered = true, proven = true, protocol = protocol),
            at + 5_000
        )

}
