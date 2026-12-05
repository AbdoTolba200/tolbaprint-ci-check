package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 50.45: a named printer narrows the recovery plan's candidates to that printer and nothing else. */
class RecoveryTargetPreferenceTest {

    private data class Cand(val printerId: String)

    private val original = Cand("prn-original")
    private val other = Cand("prn-other")
    private val candidates = listOf(original, other)

    @Test
    fun noPreferenceKeepsTheCandidateListAsItWas() {
        assertSame(candidates, RecoveryTargetPreference.narrow(candidates, null) { it.printerId })
    }

    @Test
    fun blankPreferenceIsTreatedAsNoPreference() {
        assertSame(candidates, RecoveryTargetPreference.narrow(candidates, "   ") { it.printerId })
    }

    @Test
    fun namedPrinterIsTheOnlyCandidateLeft() {
        assertEquals(listOf(other), RecoveryTargetPreference.narrow(candidates, "prn-other") { it.printerId })
    }

    @Test
    fun namingTheOriginalLeavesOnlyTheOriginal() {
        assertEquals(listOf(original), RecoveryTargetPreference.narrow(candidates, "prn-original") { it.printerId })
    }

    @Test
    fun namingAnotherPrinterRemovesTheOriginalSoItCannotBeAFallback() {
        val narrowed = RecoveryTargetPreference.narrow(candidates, "prn-other") { it.printerId }
        assertEquals(1, narrowed.size)
        assertFalse(narrowed.any { it.printerId == original.printerId })
    }

    @Test
    fun aPrinterThatIsNotACandidateYieldsNoCandidateAtAll() {
        // Not a fallback and not an addition: the plan must come back with no target and say why.
        assertEquals(emptyList<Cand>(), RecoveryTargetPreference.narrow(candidates, "prn-gone") { it.printerId })
    }

    @Test
    fun preferenceIsMatchedAfterTrimming() {
        assertEquals(listOf(other), RecoveryTargetPreference.narrow(candidates, " prn-other ") { it.printerId })
    }

    // ---- allows: the same rule as a question, for the original printer that is never filtered out ----

    @Test
    fun withoutAPickAnyPrinterMayBeTargeted() {
        assertTrue(RecoveryTargetPreference.allows("prn-original", null))
        assertTrue(RecoveryTargetPreference.allows("prn-original", "  "))
    }

    @Test
    fun thePickedPrinterMayBeTargeted() {
        assertTrue(RecoveryTargetPreference.allows("prn-other", "prn-other"))
        assertTrue(RecoveryTargetPreference.allows("prn-other", " prn-other "))
    }

    @Test
    fun anotherPrinterMayNotBeTargetedWhenHePickedOne() {
        assertFalse(RecoveryTargetPreference.allows("prn-original", "prn-other"))
    }
}
