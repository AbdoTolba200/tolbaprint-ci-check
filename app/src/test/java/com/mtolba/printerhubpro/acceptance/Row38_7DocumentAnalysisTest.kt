package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.core.BlankPageDetector
import com.mtolba.printerhubpro.printing.DecisionPolicy
import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintDecisionEngine
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import com.mtolba.printerhubpro.printing.ReportedTray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 38.7, full sentence: "Document Analysis: test multi-page files, different sizes, colour or
 * mono content, blank pages, copies and Duplex."
 *
 * Covered on the JVM by the pure decision code only: blank vs inked pixels, mixed page sizes warning and
 * rejection, duplex and colour refusals reported with their reasons, copies carried into the needs. Not covered: opening real multi-page
 * PDFs and rendering pages (needs a device or Robolectric with real PDFs). Row stays partial.
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row38_7DocumentAnalysisTest {
    private val a4 = "iso_a4_210x297mm"
    private val printer = PrinterSnapshot(
        printerId = "p", displayName = "p", protocol = "IPP", reachable = true, operationalState = "IDLE",
        trays = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaSize = a4, levelPercent = 80, ready = true)),
        supportedMediaSizes = listOf(a4), supportsColor = false, supportsDuplex = false, queuedJobs = 0
    )

    @Test fun `blank and inked pages are told apart`() {
        assertTrue(BlankPageDetector.isBlank(IntArray(10_000) { 0xFFFFFFFF.toInt() }))
        val inked = IntArray(10_000) { 0xFFFFFFFF.toInt() }
        for (i in 0 until 100) inked[i] = 0xFF000000.toInt()
        assertFalse(BlankPageDetector.isBlank(inked))
    }

    private val a3 = "iso_a3_297x420mm"

    @Test fun `a document with two page sizes is warned about`() {
        // The printer lists both sizes, so it stays eligible and the warning is reachable.
        val listsBoth = printer.copy(supportedMediaSizes = listOf(a4, a3))
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 2, pageSizes = listOf(a4, a3)), listOf(listsBoth), DecisionPolicy())
        assertEquals("p", d.chosenPrinterId)
        assertTrue(d.warnings.any { it.code == "MIXED_PAGE_SIZES" })
    }

    @Test fun `a page size the printer does not list rejects it with the reason`() {
        // printer lists only A4: the A3 page makes it ineligible, and the reason is reported.
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 2, pageSizes = listOf(a4, a3)), listOf(printer), DecisionPolicy())
        assertEquals(null, d.chosenPrinterId)
        assertTrue(d.rejected.single().blockers.any { it.code == "PAGE_SIZE_UNSUPPORTED" })
        assertTrue(d.warnings.any { it.code == "NO_ELIGIBLE_PRINTER" })
    }

    @Test fun `duplex and colour asked of a mono simplex printer are reported not hidden`() {
        // The engine refuses such a printer (a job never silently prints on one side), so the report
        // is the rejection with its blockers, not a DUPLEX_UNAVAILABLE warning on a chosen printer.
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 4, copies = 3, colorContent = true, wantsDuplex = true, mediaSize = a4),
            listOf(printer), DecisionPolicy()
        )
        assertEquals(null, d.chosenPrinterId)
        val codes = d.rejected.single().blockers.map { it.code }
        assertTrue("DUPLEX_UNSUPPORTED" in codes)
        assertTrue("COLOR_UNSUPPORTED" in codes)
        assertTrue(d.warnings.any { it.code == "NO_ELIGIBLE_PRINTER" })
        assertEquals(3, JobNeeds(pages = 4, copies = 3).copies)
    }
}
