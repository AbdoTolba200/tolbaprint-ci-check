package com.mtolba.printerhubpro.widget

import android.content.Context
import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

/**
 * Row 51.82: the widget's refresh decision is wired to something that repaints.
 *
 * [WidgetRefresh.refreshIfChanged] compares the rows the widget can show, records the new list, and
 * calls the repaint only when the comparison says a person could see a difference. The repaint is a
 * parameter, so this test proves the call fires - not merely that the comparison returns the right
 * boolean. A version of this test that only asserted [WidgetRefresh.shouldRefresh] would pass with no
 * call site wired at all, which is the defect the row was opened for.
 *
 * The context is a Mockito mock: mockito-inline is on the app test classpath, and nothing here reads
 * the context - it is only passed through to the repaint the test supplies.
 */
class WidgetRefreshTest {

    // PrintJob's other fields are required and carry no defaults; none of them is part of what the
    // widget shows, which is the point of the comparison.
    private fun job(id: String, printer: String, status: String) = PrintJob(
        id = id,
        printerName = printer,
        printerIp = "192.0.2.10",
        documentName = "doc.pdf",
        protocolUsed = "IPP",
        status = status,
    )

    @Test
    fun `the repaint fires when the visible rows change and stays quiet when they do not`() {
        val context: Context = mock(Context::class.java)
        var repaints = 0
        val countingRepaint: (Context) -> Unit = { repaints++ }

        WidgetRefresh.recordPaintedJobs(emptyList())

        val first = listOf(job("j1", "LaserJet", "QUEUED"))
        assertTrue(WidgetRefresh.refreshIfChanged(context, first, countingRepaint))
        assertEquals(1, repaints)
        assertEquals(first, WidgetRefresh.currentLastPaintedJobs())

        // The same rows again: nothing a person can see changed, so nothing repaints.
        assertFalse(WidgetRefresh.refreshIfChanged(context, listOf(job("j1", "LaserJet", "QUEUED")), countingRepaint))
        assertEquals(1, repaints)

        // A status change is visible on the widget.
        val completed = listOf(job("j1", "LaserJet", "COMPLETED"))
        assertTrue(WidgetRefresh.refreshIfChanged(context, completed, countingRepaint))
        assertEquals(2, repaints)
        assertEquals(completed, WidgetRefresh.currentLastPaintedJobs())
    }

    @Test
    fun `a change outside the rows the widget shows does not repaint`() {
        val context: Context = mock(Context::class.java)
        var repaints = 0
        val countingRepaint: (Context) -> Unit = { repaints++ }

        // Four rows, the widget shows three: the fourth changing is invisible to it.
        val four = (1..4).map { job("j$it", "LaserJet", "QUEUED") }
        WidgetRefresh.recordPaintedJobs(four)
        val fourthChanged = (1..3).map { job("j$it", "LaserJet", "QUEUED") } + job("j4", "LaserJet", "COMPLETED")

        assertFalse(WidgetRefresh.refreshIfChanged(context, fourthChanged, countingRepaint))
        assertEquals(0, repaints)
        // And the record still moves on, so the next comparison is against the newest list.
        assertEquals(fourthChanged, WidgetRefresh.currentLastPaintedJobs())
    }
}
