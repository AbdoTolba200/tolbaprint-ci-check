package com.mtolba.printerhubpro.core

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * §51.22: the "why did this show up" list gives the evidence the classification was built on,
 * each row with its source and the time it was read.
 *
 * The evidence here is written out by hand, so the expected rows and times are literals and
 * not values the code under test produced.
 */
class ExplainClassificationTest {

    /**
     * The engine answers only where libprinter_core is loaded. A JVM unit test has no such library,
     * so an engine-backed assertion here is skipped rather than failed: the same assertion runs on a
     * device, and the engine's own half is proven in Rust.
     */
    private fun engineLoaded(): Boolean = runCatching { DiscoveryFingerprint.bandOf("{}") }.isSuccess

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private val cairo: TimeZone = TimeZone.getTimeZone("Africa/Cairo")

    private fun evidence(weight: Int, source: String, claim: String, atMs: Long = 1_700_000_000_000L) =
        FingerprintEvidence(
            layer = FingerprintLayer.NAMING,
            source = source,
            claim = claim,
            weight = weight,
            observedAtMs = atMs
        )

    private fun verdict(evidence: List<FingerprintEvidence>, contradictions: List<String> = emptyList()) =
        FingerprintVerdict(
            confidence = 72,
            band = DeviceBand.PRINTER_CANDIDATE,
            evidence = evidence,
            contradictions = contradictions,
            looksLikeNonPrinter = false
        )

    @Test
    fun theReadTimeIsShownInTheZoneItWasAskedFor() {
        Assume.assumeTrue("engine-backed: the explanation comes from libprinter_core", engineLoaded())
        val inUtc = DiscoveryFingerprint.explainClassification(verdict(listOf(evidence(5, "SNMP", "sysDescr"))), utc)
        val inCairo = DiscoveryFingerprint.explainClassification(verdict(listOf(evidence(5, "SNMP", "sysDescr"))), cairo)
        assertEquals("2023-11-14 22:13", inUtc.evidence.single().readAtText)
        assertEquals("2023-11-15 00:13", inCairo.evidence.single().readAtText)
    }

    @Test
    fun anEntryWithNoReadTimeShowsNoTimeRatherThanTheEpoch() {
        Assume.assumeTrue("engine-backed: the explanation comes from libprinter_core", engineLoaded())
        val explanation = DiscoveryFingerprint.explainClassification(
            verdict(listOf(evidence(5, "SNMP", "sysDescr", atMs = 0L))),
            utc
        )
        assertEquals("", explanation.evidence.single().readAtText)
    }

}
