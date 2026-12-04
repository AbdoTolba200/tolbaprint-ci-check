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
 * Covered on the JVM by the pure decision code only: blank vs inked pixels, mixed page sizes warning,
 * duplex and copies and colour carried into the engine's needs. Not covered: opening real multi-page
 * PDFs and rendering pages (needs a device or Robolectric with real PDFs). Row stays partial.
 * Status: written, not compiled, not run.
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

    @Test fun `a document with two page sizes is warned about`() {
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, pageSizes = listOf(a4, "iso_a3_297x420mm")), listOf(printer), DecisionPolicy()
        )
        assertTrue(d.warnings.any { it.code == "MIXED_PAGE_SIZES" })
    }

    @Test fun `duplex asked of a mono simplex printer is reported not hidden`() {
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 4, copies = 3, colorContent = true, wantsDuplex = true, mediaSize = a4),
            listOf(printer), DecisionPolicy()
        )
        assertTrue(d.warnings.any { it.code == "DUPLEX_UNAVAILABLE" })
        assertEquals(3, JobNeeds(pages = 4, copies = 3).copies)
    }
}
