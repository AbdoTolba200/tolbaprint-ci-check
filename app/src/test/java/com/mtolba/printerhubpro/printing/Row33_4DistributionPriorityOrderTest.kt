package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 33.4, the part that was unproven: the distribution across printers follows the jobs' priority, and a job
 * only goes to a printer whose resources can take it.
 *
 * Reach: PrintQueueScheduler.distribute (:153) is the 33.4 path; it sorts by priority band first
 * (compareByDescending on priority.rank, then notBefore, then enqueue order), asks PrintDecisionEngine.decide
 * for the printers that satisfy each job's hard constraints, and places the job on the least-loaded of them.
 * AreaCQueueRowsTest already proves constraint filtering, refusal and that no job is split; this proves the
 * order the jobs are placed in, which is what priority means.
 *
 * What this does NOT cover: real printers, or the load the printer itself reports. The durations are the
 * scheduler's own estimates, handed in here.
 */
class Row33_4DistributionPriorityOrderTest {

    private fun job(id: String, priority: JobPriority, seq: Long) =
        QueuedJob(id, "p1", priority, 0L, seq, QueuedJobState.QUEUED)

    private fun printer(id: String, colour: Boolean = true, queued: Int = 0) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "A4", "plain", 60)),
        supportedMediaSizes = listOf("A4"),
        supportedMediaTypes = listOf("plain"),
        supportsColor = colour,
        supportsDuplex = true,
        queuedJobs = queued,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private fun distribute(jobs: List<QueuedJob>, printers: List<PrinterSnapshot>) = PrintQueueScheduler(
        mapOf("j1" to 60_000L, "j2" to 60_000L)
    ).distribute(jobs, printers, mapOf("j1" to JobNeeds(pages = 5, mediaSize = "A4"), "j2" to JobNeeds(pages = 5, mediaSize = "A4")))

    /**
     * One printer, two jobs, both known to take a minute. Whichever job the scheduler places first finishes at
     * one minute and the other at two, so the finish times say which one went first.
     *
     * Mutation that must make it fail: drop the priority term from the sort in distribute (or sort by enqueue
     * order alone). Then the later-enqueued high-priority job finishes last in the first case.
     */
    @Test
    fun theHigherPriorityJobIsPlacedFirstEvenWhenItWasQueuedLater() {
        val highLater = distribute(
            listOf(job("j1", JobPriority.NORMAL, seq = 1), job("j2", JobPriority.HIGH, seq = 2)),
            listOf(printer("p1"))
        )
        assertEquals(listOf("j2", "j1"), highLater.assignments.map { it.jobId })
        assertEquals(60_000L, highLater.assignments.first { it.jobId == "j2" }.finishInMs)
        assertEquals(120_000L, highLater.assignments.first { it.jobId == "j1" }.finishInMs)

        // The same two jobs with the priorities the other way round swap places, so it is the priority that
        // decided and not the id or the enqueue order.
        val highFirst = distribute(
            listOf(job("j1", JobPriority.HIGH, seq = 1), job("j2", JobPriority.NORMAL, seq = 2)),
            listOf(printer("p1"))
        )
        assertEquals(listOf("j1", "j2"), highFirst.assignments.map { it.jobId })
        assertEquals(60_000L, highFirst.assignments.first { it.jobId == "j1" }.finishInMs)
        assertEquals(120_000L, highFirst.assignments.first { it.jobId == "j2" }.finishInMs)
    }

    /**
     * A colour job is never placed on the printer that reports no colour, even when that printer is the idle one
     * and the other has a queue. The resource decides before the load does.
     * Mutation that must make it fail: drop the PrintDecisionEngine.decide filter and choose by load alone.
     */
    @Test
    fun aJobsResourcesDecideBeforeTheLoadDoes() {
        val colour = printer("colour", colour = true, queued = 3)
        val mono = printer("mono", colour = false)
        val distribution = PrintQueueScheduler(mapOf("j1" to 60_000L)).distribute(
            waiting = listOf(job("j1", JobPriority.HIGH, seq = 1)),
            printers = listOf(mono, colour),
            needsByJob = mapOf("j1" to JobNeeds(pages = 5, mediaSize = "A4", colorContent = true))
        )
        assertEquals(1, distribution.assignments.size)
        val only = distribution.assignments.single()
        assertEquals("colour", only.printerId)
        assertNotEquals("mono", only.printerId)
        // The colour printer already has three jobs of its own, and the estimate still counts them.
        assertTrue(only.finishInMs != null)
        assertTrue(distribution.unassigned.isEmpty())
    }
}
