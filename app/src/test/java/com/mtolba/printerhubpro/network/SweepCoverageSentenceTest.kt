package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A2: the coverage flag has to reach the sentence the screen shows, not just the bridge JSON. A sweep
 * of one /24 of a /16 network must say so whether or not it found anything, because a partial scan
 * reported as a clean result is the defect class this whole change exists for.
 */
class SweepCoverageSentenceTest {

    private fun coverage(narrowed: Boolean, prefixLength: Int = 24) = SweepCoverage(
        prefix = "10.0.2",
        startHost = 1,
        endHost = 254,
        source = "derived",
        interfaceName = "wlan0",
        interfaceAddress = "10.0.2.15",
        interfacePrefixLength = prefixLength,
        narrowed = narrowed
    )

    @Test
    fun aNarrowedSweepSaysWhatItCoveredEvenWithNoDevices() {
        val sweep = LanSweep(devices = emptyList(), coverage = coverage(narrowed = true, prefixLength = 16))
        val sentence = sweepSentenceSuffix(sweep)
        assertTrue(sentence, sentence.contains("10.0.2.1-254"))
        assertTrue(sentence, sentence.contains("/16"))
        assertTrue(sentence, sentence.contains("wlan0"))
    }

    @Test
    fun aSlash24SweepAddsNoCaveat() {
        val sweep = LanSweep(devices = emptyList(), coverage = coverage(narrowed = false))
        assertEquals("", sweepSentenceSuffix(sweep))
    }

    @Test
    fun aTruncatedAndNarrowedSweepSaysBoth() {
        val sweep = LanSweep(
            devices = emptyList(),
            truncated = true,
            hostsInRange = 254,
            hostsNotReached = 100,
            coverage = coverage(narrowed = true, prefixLength = 16)
        )
        val sentence = sweepSentenceSuffix(sweep)
        assertTrue(sentence, sentence.contains("100"))
        assertTrue(sentence, sentence.contains("10.0.2.1-254"))
    }

    /**
     * Situation 2 changed what a refusal says, so this case now asserts the pair that is the rule:
     * a refusal the app knows reads as a sentence in the app's words with no machine detail, and a
     * refusal it does not know keeps its code so it does not borrow a known one's meaning.
     */
    @Test
    fun aSweepThatNeverRanSaysSoInTheAppsWords() {
        val sweep = LanSweep(
            devices = emptyList(),
            refused = true,
            refusalCode = "NO_USABLE_INTERFACE",
            refusalDetail = "noActiveInterfaceNamed"
        )
        val sentence = sweepSentenceSuffix(sweep)
        assertTrue("it says the phone is not on a local network", sentence.contains("شبكة محلية"))
        assertFalse(
            "a known refusal must not print its machine detail at the person",
            sentence.contains("noActiveInterfaceNamed")
        )
    }

    @Test
    fun aRefusalTheAppDoesNotKnowKeepsItsCode() {
        val sweep = LanSweep(
            devices = emptyList(),
            refused = true,
            refusalCode = "SOMETHING_NEW",
            refusalDetail = "why it happened"
        )
        val sentence = sweepSentenceSuffix(sweep)
        assertTrue("an unknown refusal keeps its own name", sentence.contains("SOMETHING_NEW"))
        assertTrue("and its detail", sentence.contains("why it happened"))
    }

    @Test
    fun noSweepReportAddsNothing() {
        assertEquals("", sweepSentenceSuffix(null))
    }
}
