package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import com.mtolba.printerhubpro.document.JobOptionPlan
import com.mtolba.printerhubpro.document.ResolvedOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.26: the margin arrives on the job bridge as a tri-state, and it survives every document.
 *
 * The trap this exists for: JobOptionPlan.effective() rebuilds the resolved options from the document's
 * override, and DocOptions has no margin field. Unless the job's margin is carried through, every
 * document that overrides anything at all - a paper size, a copy count - silently loses the margin the
 * user chose, and the job prints with no margin while the screen still shows one.
 */
class Row34_26MarginArgTest {

    private fun job(marginHundredthsOfMm: Int? = null, specified: Boolean = false) = ResolvedOptions(
        copies = 1,
        duplex = false,
        colorMode = null,
        paperSize = null,
        pagesPerSheet = 1,
        marginHundredthsOfMm = marginHundredthsOfMm,
        marginSpecified = specified
    )

    @Test
    fun `an absent key keeps the job's margin`() {
        val current = job(marginHundredthsOfMm = 700, specified = true)
        val after = PrintJobArgs.marginOf(mapOf(PrintJobArgs.COPIES to 3), current)
        assertEquals(700, after.marginHundredthsOfMm)
        assertTrue(after.marginSpecified)
    }

    @Test
    fun `a present null clears the margin, which is not the same as saying nothing`() {
        val current = job(marginHundredthsOfMm = 700, specified = true)
        val cleared = PrintJobArgs.marginOf(mapOf(PrintJobArgs.MARGIN_MILLIMETRES to null), current)
        assertTrue(cleared.marginSpecified)
        assertNull(cleared.marginHundredthsOfMm)
        // And the absent case is still distinguishable from it, which is the whole point of the flag.
        assertFalse(PrintJobArgs.marginOf(emptyMap<String, Any?>(), job()).marginSpecified)
    }

    @Test
    fun `zero is a real request, not a missing value`() {
        val set = PrintJobArgs.marginOf(mapOf(PrintJobArgs.MARGIN_MILLIMETRES to 0), job())
        assertTrue(set.marginSpecified)
        assertEquals(0, set.marginHundredthsOfMm)
    }

    @Test
    fun `a negative margin is clamped at the bridge, never carried`() {
        // The bridge speaks millimetres and the job keeps hundredths: -4 mm is floored at 0 mm, so the
        // job's value is 0 hundredths, not -400.
        val set = PrintJobArgs.marginOf(mapOf(PrintJobArgs.MARGIN_MILLIMETRES to -4), job())
        assertEquals(0, set.marginHundredthsOfMm)
    }

    @Test
    fun `jobOptions keeps the margin when the call changes another option`() {
        val current = job(marginHundredthsOfMm = 1200, specified = true)
        val after = PrintJobArgs.jobOptions(mapOf(PrintJobArgs.COPIES to 4), current)
        assertEquals(4, after.copies)
        assertEquals(1200, after.marginHundredthsOfMm)
        assertTrue(after.marginSpecified)
    }

    @Test
    fun `a document that overrides paper size does not lose the job's margin`() {
        val plan = JobOptionPlan(job(marginHundredthsOfMm = 1200, specified = true))
        plan.override(0, DocOptions(paperSize = "A4"))
        assertEquals("A4", plan.effective(0).paperSize)
        // The line that would otherwise be a silent loss: the margin is job-wide, and DocOptions has
        // no margin field to override it with.
        assertEquals(1200, plan.effective(0).marginHundredthsOfMm)
        assertTrue(plan.effective(0).marginSpecified)
        // The document with no override keeps it too.
        assertEquals(1200, plan.effective(1).marginHundredthsOfMm)
    }
}
