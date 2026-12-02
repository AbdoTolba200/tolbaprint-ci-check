package com.mtolba.printerhubpro.core

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.22: the "why did this show up" list gives the evidence the classification was built on,
 * each row with its source and the time it was read.
 *
 * The evidence here is written out by hand, so the expected rows and times are literals and
 * not values the code under test produced.
 */
class ExplainClassificationTest {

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
    fun everyRowKeepsItsClaimSourceAndWeight() {
        val explanation = DiscoveryFingerprint.explainClassification(
            verdict(listOf(evidence(7, "PJL INFO ID", "MODEL=HL-L2350DW"))),
            utc
        )
        val row = explanation.evidence.single()
        assertEquals("MODEL=HL-L2350DW", row.claim)
        assertEquals("PJL INFO ID", row.source)
        assertEquals(7, row.weight)
        assertEquals(1_700_000_000_000L, row.readAtMs)
    }

    @Test
    fun theStrongestEvidenceIsFirst() {
        val explanation = DiscoveryFingerprint.explainClassification(
            verdict(
                listOf(
                    evidence(3, "reverse dns", "host name looks like a printer"),
                    evidence(9, "MAC OUI", "HP"),
                    evidence(5, "SNMP", "sysDescr")
                )
            ),
            utc
        )
        assertEquals(listOf(9, 5, 3), explanation.evidence.map { it.weight })
    }

    @Test
    fun theReadTimeIsShownInTheZoneItWasAskedFor() {
        val inUtc = DiscoveryFingerprint.explainClassification(verdict(listOf(evidence(5, "SNMP", "sysDescr"))), utc)
        val inCairo = DiscoveryFingerprint.explainClassification(verdict(listOf(evidence(5, "SNMP", "sysDescr"))), cairo)
        assertEquals("2023-11-14 22:13", inUtc.evidence.single().readAtText)
        assertEquals("2023-11-15 00:13", inCairo.evidence.single().readAtText)
    }

    @Test
    fun anEntryWithNoReadTimeShowsNoTimeRatherThanTheEpoch() {
        val explanation = DiscoveryFingerprint.explainClassification(
            verdict(listOf(evidence(5, "SNMP", "sysDescr", atMs = 0L))),
            utc
        )
        assertEquals("", explanation.evidence.single().readAtText)
    }

    @Test
    fun contradictionsAreCarriedThroughAndNotFoldedIntoTheEvidence() {
        val explanation = DiscoveryFingerprint.explainClassification(
            verdict(
                listOf(evidence(9, "MAC OUI", "HP")),
                listOf("MAC says HP but the HTTP page calls itself a network camera")
            ),
            utc
        )
        assertEquals(1, explanation.evidence.size)
        assertEquals(1, explanation.contradictions.size)
        assertTrue(explanation.contradictions.single().contains("network camera"))
    }

    @Test
    fun theHeadlineNamesTheBandAndCountsTheEvidenceAndItsLayers() {
        val explanation = DiscoveryFingerprint.explainClassification(
            verdict(listOf(evidence(9, "MAC OUI", "HP"), evidence(5, "SNMP", "sysDescr"))),
            utc
        )
        assertTrue(explanation.headline.startsWith(DeviceBand.PRINTER_CANDIDATE.arabicLabel))
        assertTrue(explanation.headline.contains("2"))
    }

    @Test
    fun aVerdictWithNoEvidenceStillExplainsItself() {
        val explanation = DiscoveryFingerprint.explainClassification(verdict(emptyList()), utc)
        assertTrue(explanation.evidence.isEmpty())
        assertTrue(explanation.headline.startsWith(DeviceBand.PRINTER_CANDIDATE.arabicLabel))
    }
}
