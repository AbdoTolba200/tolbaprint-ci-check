package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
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

    @Test
    fun aSweepThatNeverRanNamesItsCode() {
        val sweep = LanSweep(
            devices = emptyList(),
            refused = true,
            refusalCode = "NO_USABLE_INTERFACE",
            refusalDetail = "noActiveInterfaceNamed"
        )
        val sentence = sweepSentenceSuffix(sweep)
        assertTrue(sentence, sentence.contains("noActiveInterfaceNamed"))
    }

    @Test
    fun noSweepReportAddsNothing() {
        assertEquals("", sweepSentenceSuffix(null))
    }
}
