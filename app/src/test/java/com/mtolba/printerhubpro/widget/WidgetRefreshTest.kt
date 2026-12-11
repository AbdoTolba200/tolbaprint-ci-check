package com.mtolba.printerhubpro.widget

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.53: the widget repaints when a job write changes what it shows, and not otherwise.
 *
 * The widget's line is the last three jobs, each with its printer and what happened to it. A progress
 * tick on a job that is already on the line changes nothing a person reads there, and a repaint for it
 * is a home-screen flicker with no new information. A status change on any of the three IS new
 * information - that is how "printing" becomes "finished" on the home screen.
 */
class WidgetRefreshTest {

    private fun job(
        id: String,
        printer: String = "Office LaserJet",
        status: JobStatus = JobStatus.PRINTING,
        progress: Int = -1
    ) = PrintJob(
        id = id,
        printerName = printer,
        printerIp = "10.0.0.5",
        documentName = "report.pdf",
        protocolUsed = "IPP",
        status = status.name,
        progressPercent = progress
    )

    @Test
    fun `a new job at the top is a repaint`() {
        val before = listOf(job("a"), job("b"))
        val after = listOf(job("c"), job("a"), job("b"))
        assertTrue(WidgetRefresh.shouldRefresh(before, after))
    }

    @Test
    fun `a status change on a job the widget shows is a repaint`() {
        val before = listOf(job("a", status = JobStatus.PRINTING), job("b"))
        val after = listOf(job("a", status = JobStatus.SUCCESS), job("b"))
        assertTrue(WidgetRefresh.shouldRefresh(before, after))
    }

    @Test
    fun `a failure on the newest job is a repaint`() {
        val before = listOf(job("a", status = JobStatus.SUBMITTED))
        val after = listOf(job("a", status = JobStatus.FAILED))
        assertTrue(WidgetRefresh.shouldRefresh(before, after))
    }

    @Test
    fun `a progress tick on a shown job is not a repaint`() {
        // Same id, same printer, same status: the widget reads none of the fields that moved.
        val before = listOf(job("a", status = JobStatus.PRINTING, progress = 10))
        val after = listOf(job("a", status = JobStatus.PRINTING, progress = 60))
        assertFalse(WidgetRefresh.shouldRefresh(before, after))
    }

    @Test
    fun `a change on the fourth job is not a repaint, because the widget does not show it`() {
        val before = listOf(job("a"), job("b"), job("c"), job("d", status = JobStatus.SUCCESS))
        val after = listOf(job("a"), job("b"), job("c"), job("d", status = JobStatus.FAILED))
        assertFalse(WidgetRefresh.shouldRefresh(before, after))
    }

    @Test
    fun `a fourth job arriving is not a repaint either`() {
        val before = listOf(job("a"), job("b"), job("c"))
        val after = listOf(job("a"), job("b"), job("c"), job("d"))
        assertFalse(WidgetRefresh.shouldRefresh(before, after))
    }

    @Test
    fun `a renamed printer on a shown job is a repaint`() {
        val before = listOf(job("a", printer = "Office LaserJet"))
        val after = listOf(job("a", printer = "Office LaserJet (2)"))
        assertTrue(WidgetRefresh.shouldRefresh(before, after))
    }

    @Test
    fun `the first list after none is a repaint, because the widget may have been placed while the app was closed`() {
        assertTrue(WidgetRefresh.shouldRefresh(emptyList(), listOf(job("a"))))
        assertFalse(WidgetRefresh.shouldRefresh(emptyList(), emptyList()))
    }

    @Test
    fun `the widget shows three jobs, and that number lives in one place`() {
        assertTrue(WidgetRefresh.RECENT_JOB_COUNT == 3)
        val four = listOf(job("a"), job("b"), job("c"), job("d"))
        assertTrue(WidgetRefresh.signature(four).size == WidgetRefresh.RECENT_JOB_COUNT)
    }
}
