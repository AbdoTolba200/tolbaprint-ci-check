package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 34.4: the reason line for a plan with uncertain units, in the words the card shows.
 *
 * The count used to be substituted into one template, so the screen could say "1 وحدة" in the reason and
 * "1 unit" in the sentence under it. Each form is now written, and these tests pin all four.
 */
class RecoveryUnknownUnitsReasonTest {

    @Test
    fun `one uncertain unit reads as one unit, and the verbs and pronoun agree with it`() {
        assertEquals(
            "وحدة واحدة قد تكون خرجت من الطابعة ولم تتأكد. لن أعيدها تلقائيًا؛ إعادة إرسالها قد تطبع نسخة مكررة.",
            PrintRecoveryPlanner.unknownUnitsReasonAr(1)
        )
    }

    @Test
    fun `two uncertain units take the dual in the noun, the verb and the pronoun`() {
        assertEquals(
            "وحدتان قد تكونان خرجتا من الطابعة ولم تتأكدا. لن أعيدهما تلقائيًا؛ إعادة إرسالهما قد تطبع نسخة مكررة.",
            PrintRecoveryPlanner.unknownUnitsReasonAr(2)
        )
    }

    @Test
    fun `three to ten take the plural`() {
        assertTrue(PrintRecoveryPlanner.unknownUnitsReasonAr(3).startsWith("3 وحدات قد تكون خرجت"))
        assertTrue(PrintRecoveryPlanner.unknownUnitsReasonAr(10).startsWith("10 وحدات قد تكون خرجت"))
    }

    @Test
    fun `eleven and above take the counted singular`() {
        assertTrue(PrintRecoveryPlanner.unknownUnitsReasonAr(11).startsWith("11 وحدة قد تكون خرجت"))
        assertTrue(PrintRecoveryPlanner.unknownUnitsReasonAr(120).startsWith("120 وحدة قد تكون خرجت"))
    }

    @Test
    fun `no count is ever written straight into the unit noun`() {
        for (count in listOf(1, 2, 3, 10, 11, 120)) {
            val reason = PrintRecoveryPlanner.unknownUnitsReasonAr(count)
            assertFalse("count $count produced a substituted noun: $reason", reason.startsWith("1 وحدة "))
            assertFalse("count $count produced a substituted noun: $reason", reason.startsWith("2 وحدة "))
        }
    }
}
