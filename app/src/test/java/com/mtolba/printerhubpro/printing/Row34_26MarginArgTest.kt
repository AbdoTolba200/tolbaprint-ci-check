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

    private fun job(marginMm: Int? = null, specified: Boolean = false) = ResolvedOptions(
        copies = 1,
        duplex = false,
        colorMode = null,
        paperSize = null,
        pagesPerSheet = 1,
        marginMm = marginMm,
        marginSpecified = specified
    )

    @Test
    fun `an absent key keeps the job's margin`() {
        val current = job(marginMm = 7, specified = true)
        val after = PrintJobArgs.marginOf(mapOf(PrintJobArgs.COPIES to 3), current)
        assertEquals(7, after.marginMm)
        assertTrue(after.marginSpecified)
    }

    @Test
    fun `a present null clears the margin, which is not the same as saying nothing`() {
        val current = job(marginMm = 7, specified = true)
        val cleared = PrintJobArgs.marginOf(mapOf(PrintJobArgs.MARGIN_MM to null), current)
        assertTrue(cleared.marginSpecified)
        assertNull(cleared.marginMm)
        // And the absent case is still distinguishable from it, which is the whole point of the flag.
        assertFalse(PrintJobArgs.marginOf(emptyMap<String, Any?>(), job()).marginSpecified)
    }

    @Test
    fun `zero is a real request, not a missing value`() {
        val set = PrintJobArgs.marginOf(mapOf(PrintJobArgs.MARGIN_MM to 0), job())
        assertTrue(set.marginSpecified)
        assertEquals(0, set.marginMm)
    }

    @Test
    fun `a negative margin is clamped at the bridge, never carried`() {
        val set = PrintJobArgs.marginOf(mapOf(PrintJobArgs.MARGIN_MM to -4), job())
        assertEquals(0, set.marginMm)
    }

    @Test
    fun `jobOptions keeps the margin when the call changes another option`() {
        val current = job(marginMm = 12, specified = true)
        val after = PrintJobArgs.jobOptions(mapOf(PrintJobArgs.COPIES to 4), current)
        assertEquals(4, after.copies)
        assertEquals(12, after.marginMm)
        assertTrue(after.marginSpecified)
    }

    @Test
    fun `a document that overrides paper size does not lose the job's margin`() {
        val plan = JobOptionPlan(job(marginMm = 12, specified = true))
        plan.override(0, DocOptions(paperSize = "A4"))
        assertEquals("A4", plan.effective(0).paperSize)
        // The line that would otherwise be a silent loss: the margin is job-wide, and DocOptions has
        // no margin field to override it with.
        assertEquals(12, plan.effective(0).marginMm)
        assertTrue(plan.effective(0).marginSpecified)
        // The document with no override keeps it too.
        assertEquals(12, plan.effective(1).marginMm)
    }
}
