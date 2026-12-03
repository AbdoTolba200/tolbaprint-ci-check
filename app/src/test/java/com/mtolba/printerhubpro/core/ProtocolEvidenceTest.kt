package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An open port is not a supported protocol. Only an answer to the protocol itself makes it
 * eligible for printing, and nothing is ever attempted on hope.
 */
class ProtocolEvidenceTest {

    @Test
    fun theRecordedAnswersMapOntoTheRank() {
        assertEquals(PortAnswerRank.ANSWERED, PortAnswerRank.of(PortAnswer.MEANINGFUL_DATA))
        assertEquals(PortAnswerRank.OPEN_NO_ANSWER, PortAnswerRank.of(PortAnswer.ACCEPTED_ONLY))
        assertEquals(PortAnswerRank.CLOSED, PortAnswerRank.of(PortAnswer.CLOSED))
        assertEquals(PortAnswerRank.NOT_PROBED, PortAnswerRank.of(null))
    }

    @Test
    fun anOpenPortWithoutAnAnswerIsNotEligible() {
        val evidence = listOf(PortEvidence(9100, "RAW", PortAnswerRank.OPEN_NO_ANSWER))
        val raw = ProtocolEvidence.eligibility("RAW", evidence)
        assertFalse(raw.eligible)
        assertEquals(PortAnswerRank.OPEN_NO_ANSWER, raw.answer)
        assertEquals(9100, raw.port)
        assertTrue(ProtocolEvidence.printEligible(evidence).isEmpty())
        assertFalse(ProtocolEvidence.hasConfirmedPath(evidence))
    }

    @Test
    fun onlyAProtocolAnswerMakesAProtocolEligible() {
        val answered = listOf(PortEvidence(631, "IPP", PortAnswerRank.ANSWERED))
        assertTrue(ProtocolEvidence.eligibility("IPP", answered).eligible)
        assertEquals(listOf("IPP"), ProtocolEvidence.printEligible(answered).map { it.protocol })
    }

    @Test
    fun theStrongestAnswerForAProtocolWins() {
        val evidence = listOf(
            PortEvidence(9100, "RAW", PortAnswerRank.OPEN_NO_ANSWER),
            PortEvidence(9101, "RAW", PortAnswerRank.ANSWERED),
            PortEvidence(9102, "RAW", PortAnswerRank.CLOSED)
        )
        val raw = ProtocolEvidence.eligibility("RAW", evidence)
        assertTrue(raw.eligible)
        assertEquals(9101, raw.port)
    }

    @Test
    fun aProbeThatNeverRanIsNotEvidenceOfAnything() {
        val eligibility = ProtocolEvidence.eligibility("LPD", emptyList())
        assertEquals(PortAnswerRank.NOT_PROBED, eligibility.answer)
        assertFalse(eligibility.eligible)
        assertEquals(0, eligibility.port)
        assertTrue(ProtocolEvidence.discoveredOnly(emptyList()).isEmpty())
    }

    @Test
    fun aClosedPortIsNotShownAsDiscovered() {
        val evidence = listOf(PortEvidence(515, "LPD", PortAnswerRank.CLOSED))
        assertTrue(ProtocolEvidence.discoveredOnly(evidence).isEmpty())
        assertEquals("المنفذ مغلق", ProtocolEvidence.eligibility("LPD", evidence).label)
    }

    @Test
    fun anOpenPortIsShownAsDiscoveredButNeverAsPrintable() {
        val evidence = listOf(PortEvidence(9100, "RAW", PortAnswerRank.OPEN_NO_ANSWER))
        assertEquals(listOf("RAW"), ProtocolEvidence.discoveredOnly(evidence).map { it.protocol })
        assertTrue(ProtocolEvidence.printEligible(evidence).isEmpty())
        assertEquals("منفذ مفتوح فقط، لم يُؤكَّد", ProtocolEvidence.discoveredOnly(evidence).single().label)
    }

    @Test
    fun everyProtocolIsReportedInTheOrderTheAppTriesThem() {
        val evidence = listOf(
            PortEvidence(515, "LPD", PortAnswerRank.ANSWERED),
            PortEvidence(631, "IPP", PortAnswerRank.ANSWERED),
            PortEvidence(9100, "RAW", PortAnswerRank.OPEN_NO_ANSWER)
        )
        assertEquals(listOf("IPP", "RAW", "LPD"), ProtocolEvidence.eligibility(evidence).map { it.protocol })
        assertEquals(listOf("IPP", "LPD"), ProtocolEvidence.printEligible(evidence).map { it.protocol })
    }

    @Test
    fun protocolNamesAreCaseInsensitiveAndUnknownTextIsNotAnAnswer() {
        val evidence = listOf(PortEvidence(631, "ipp", PortAnswerRank.ANSWERED))
        assertTrue(ProtocolEvidence.eligibility("IPP", evidence).eligible)
        assertEquals(PortAnswerRank.NOT_PROBED, PortAnswerRank.fromKey("answered?"))
        assertEquals(PortAnswerRank.ANSWERED, PortAnswerRank.fromKey(" answered "))
        assertEquals(PortAnswerRank.NOT_PROBED, PortAnswerRank.fromKey(null))
    }

    @Test
    fun theSummaryNeverClaimsAPathThatWasNotConfirmed() {
        assertEquals(
            "لا يوجد بروتوكول مؤكد لهذه الطابعة.",
            ProtocolEvidence.summary(listOf(PortEvidence(9100, "RAW", PortAnswerRank.CLOSED)))
        )
        assertEquals(
            "منافذ مفتوحة دون تأكيد بروتوكول: RAW (9100)",
            ProtocolEvidence.summary(listOf(PortEvidence(9100, "RAW", PortAnswerRank.OPEN_NO_ANSWER)))
        )
        assertEquals(
            "مؤكد: IPP، LPD",
            ProtocolEvidence.summary(
                listOf(
                    PortEvidence(631, "IPP", PortAnswerRank.ANSWERED),
                    PortEvidence(515, "LPD", PortAnswerRank.ANSWERED)
                )
            )
        )
    }
}
