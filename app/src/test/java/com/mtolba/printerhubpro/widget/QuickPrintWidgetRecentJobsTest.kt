package com.mtolba.printerhubpro.widget

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.53: the widget's last three jobs, as rows a person can read.
 *
 * The widget shows the newest three jobs, each with the printer it went to and what happened to it.
 * Two things this test pins down, both of which would be quiet on a home screen:
 *  - a state this build cannot name reads as UNKNOWN, which says the result is not known. It must not
 *    fall back to a neighbour's word, because "Succeeded" for a job nobody can account for is a claim;
 *  - the printer is never blank. A row with no name still says which printer it was by its address.
 */
class QuickPrintWidgetRecentJobsTest {

    private fun job(
        id: String,
        printer: String = "Office LaserJet",
        ip: String = "10.0.0.5",
        status: String = JobStatus.PRINTING.name
    ) = PrintJob(
        id = id,
        printerName = printer,
        printerIp = ip,
        documentName = "report.pdf",
        protocolUsed = "IPP",
        status = status
    )

    @Test
    fun `the newest three jobs, in the order the history screen shows them`() {
        val jobs = listOf(job("a"), job("b"), job("c"), job("d"))
        val shown = QuickPrintWidgetJobs.recent(jobs)
        assertEquals(3, shown.size)
        assertEquals("Office LaserJet", shown.first().printerName)
        assertTrue(shown.all { it.status == JobStatus.PRINTING })
    }

    @Test
    fun `a fourth job is not shown`() {
        val jobs = listOf(job("a"), job("b"), job("c"), job("d", status = JobStatus.FAILED.name))
        assertTrue(QuickPrintWidgetJobs.recent(jobs).none { it.status == JobStatus.FAILED })
    }

    @Test
    fun `a state this build cannot name reads as unknown, never as a neighbour's word`() {
        val shown = QuickPrintWidgetJobs.recent(listOf(job("a", status = "SOMETHING_NEW")))
        assertEquals(JobStatus.UNKNOWN, shown.single().status)
    }

    @Test
    fun `a lower-case stored status still reads`() {
        val shown = QuickPrintWidgetJobs.recent(listOf(job("a", status = "failed")))
        assertEquals(JobStatus.FAILED, shown.single().status)
    }

    @Test
    fun `a job that failed keeps its own word`() {
        val shown = QuickPrintWidgetJobs.recent(
            listOf(job("a", status = JobStatus.FAILED.name), job("b", status = JobStatus.SUCCESS.name))
        )
        assertEquals(JobStatus.FAILED, shown[0].status)
        assertEquals(JobStatus.SUCCESS, shown[1].status)
    }

    @Test
    fun `a row with no printer name says the address instead of nothing`() {
        val shown = QuickPrintWidgetJobs.recent(listOf(job("a", printer = "  ", ip = "10.0.0.9")))
        assertEquals("10.0.0.9", shown.single().printerName)
    }

    @Test
    fun `no jobs is an empty line, not a job with no name`() {
        assertTrue(QuickPrintWidgetJobs.recent(emptyList()).isEmpty())
    }

    @Test
    fun `the count comes from the one place that holds it`() {
        val five = (1..5).map { job("j$it") }
        assertEquals(WidgetRefresh.RECENT_JOB_COUNT, QuickPrintWidgetJobs.recent(five).size)
    }
}
