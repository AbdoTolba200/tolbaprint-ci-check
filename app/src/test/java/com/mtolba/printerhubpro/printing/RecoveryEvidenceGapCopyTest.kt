package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 34: the evidence-gap lines that carry a unit count, in the words the sheet shows.
 *
 * These are the lines he reads when the plan could not be built and he is looking for the reason. The
 * count used to be substituted into one template, so the sentence could say "2 وحدة مكتملة" - broken
 * Arabic at exactly the moment the app is explaining itself. Each form is written out now, and the
 * number stays explicit in all of them.
 */
class RecoveryEvidenceGapCopyTest {

    @Test
    fun `completed units are written out for every count the printer can report`() {
        assertEquals("صفر وحدة مكتملة", PrintRecoveryPlanner.completedUnitsPhraseAr(0))
        assertEquals("وحدة واحدة مكتملة", PrintRecoveryPlanner.completedUnitsPhraseAr(1))
        assertEquals("وحدتين مكتملتين", PrintRecoveryPlanner.completedUnitsPhraseAr(2))
        assertEquals("3 وحدات مكتملة", PrintRecoveryPlanner.completedUnitsPhraseAr(3))
        assertEquals("10 وحدات مكتملة", PrintRecoveryPlanner.completedUnitsPhraseAr(10))
        assertEquals("11 وحدة مكتملة", PrintRecoveryPlanner.completedUnitsPhraseAr(11))
        assertEquals("120 وحدة مكتملة", PrintRecoveryPlanner.completedUnitsPhraseAr(120))
    }

    @Test
    fun `confirmed units are written out for every count`() {
        assertEquals("صفر وحدة مؤكدة", PrintRecoveryPlanner.confirmedUnitsPhraseAr(0))
        assertEquals("وحدة واحدة مؤكدة", PrintRecoveryPlanner.confirmedUnitsPhraseAr(1))
        assertEquals("وحدتين مؤكدتين", PrintRecoveryPlanner.confirmedUnitsPhraseAr(2))
        assertEquals("3 وحدات مؤكدة", PrintRecoveryPlanner.confirmedUnitsPhraseAr(3))
        assertEquals("11 وحدة مؤكدة", PrintRecoveryPlanner.confirmedUnitsPhraseAr(11))
    }

    @Test
    fun `the count is never dropped to make the grammar easier`() {
        // Zero is a fact the printer reported, not a silence: the sentence must still say it.
        assertTrue(PrintRecoveryPlanner.completedUnitsPhraseAr(0).contains("صفر"))
        for (count in listOf(1, 2, 3, 10, 11, 120)) {
            val phrase = PrintRecoveryPlanner.completedUnitsPhraseAr(count)
            val digits = Regex("\\d+").find(phrase)?.value
            // The dual says two as precisely as a digit does, so it is asserted by name like the singular
            // rather than skipped. From three up the digit stays, because that is where Arabic would
            // otherwise turn the number into a vague plural - the case this rule exists for.
            when (count) {
                1 -> assertEquals("وحدة واحدة مكتملة", phrase)
                2 -> assertEquals("وحدتين مكتملتين", phrase)
                else -> assertEquals("count $count is missing from: $phrase", "$count", digits)
            }
        }
    }

    @Test
    fun `no count is ever written straight into the noun`() {
        for (count in listOf(0, 1, 2, 3, 10, 11, 120)) {
            val completed = PrintRecoveryPlanner.completedUnitsPhraseAr(count)
            val confirmed = PrintRecoveryPlanner.confirmedUnitsPhraseAr(count)
            for (phrase in listOf(completed, confirmed)) {
                assertFalse("substituted noun for $count: $phrase", phrase.startsWith("1 وحدة "))
                assertFalse("substituted noun for $count: $phrase", phrase.startsWith("2 وحدة "))
            }
        }
    }
}
