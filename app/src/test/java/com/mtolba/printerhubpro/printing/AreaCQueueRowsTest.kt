package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Area C, queue rows 33.1, 33.2, 33.4, 33.6. Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class AreaCQueueRowsTest {

    private fun printer(id: String, queued: Int = 0, color: Boolean? = true) = PrinterSnapshot(
        printerId = id, displayName = "Printer $id", protocol = "IPP", reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"), supportedMediaTypes = listOf("stationery"),
        supportsColor = color, supportsDuplex = true, queuedJobs = queued,
        stateSource = "ipp", capabilitySource = "ipp", snapshotAgeSeconds = 5
    )

    private fun job(id: String, printerId: String, p: JobPriority = JobPriority.NORMAL, seq: Long = 1L) =
        QueuedJob(id, printerId, p, 0L, seq, QueuedJobState.QUEUED)

    @Test
    fun `row 33-1 the queue entry shows state, printer, priority, creation time and progress record`() {
        var now = 10_000L
        val q = PrintJobQueue({ now })
        assertTrue(q.enqueue("j1", "a", JobPriority.HIGH))
        assertTrue(q.enqueue("j2", "a", JobPriority.LOW))
        val waiting = q.snapshot("a").single { it.id == "j2" }
        assertEquals(QueuedJobState.QUEUED, waiting.state)
        assertEquals(JobPriority.LOW, waiting.priority)
        assertEquals(10_000L, waiting.enqueuedAtMs)
        assertNull(waiting.lastProgressAtMs)
        now = 11_000L
        assertEquals("j1", q.takeNext("a")?.id)
        assertTrue(q.noteProgress("j1", 12_000L))
        val running = q.snapshot("a").single { it.id == "j1" }
        assertEquals(QueuedJobState.RUNNING, running.state)
        assertEquals("a", running.printerId)
        assertEquals(11_000L, running.startedAtMs)
        assertEquals(12_000L, running.lastProgressAtMs)
        assertEquals(false, q.noteProgress("j2", 13_000L))
    }

    @Test
    fun `row 33-2 waits are estimates and an unknown duration makes the rest unknown`() {
        val s = PrintQueueScheduler(mapOf("run" to 60_000L, "a" to 30_000L, "c" to 10_000L))
        val running = QueuedJob("run", "p", JobPriority.NORMAL, 0L, 1L, QueuedJobState.RUNNING)
        val waits = s.estimateWaits("p", running, listOf(job("a", "p", seq = 2), job("b", "p", seq = 3), job("c", "p", seq = 4)), nowMs = 0L)
        assertEquals(listOf("a", "b", "c"), waits.map { it.jobId })
        assertEquals(60_000L, waits[0].startsInMs)
        assertEquals(90_000L, waits[0].finishesInMs)
        assertEquals(FactConfidence.ESTIMATED, waits[0].confidence)
        assertNull(waits[1].finishesInMs)
        assertEquals(FactConfidence.UNKNOWN, waits[1].confidence)
        assertNull(waits[2].startsInMs)
    }

    @Test
    fun `row 33-4 independent jobs spread by constraint and load, and no job is split`() {
        val s = PrintQueueScheduler(mapOf("j1" to 60_000L, "j2" to 60_000L, "j3" to 60_000L))
        val printers = listOf(printer("a"), printer("b"), printer("mono", color = false))
        val needs = mapOf(
            "j1" to JobNeeds(pages = 5, mediaSize = "A4"),
            "j2" to JobNeeds(pages = 5, mediaSize = "A4"),
            "j3" to JobNeeds(pages = 5, mediaSize = "A4", colorContent = true),
            "jx" to JobNeeds(pages = 5, mediaSize = "A3")
        )
        val d = s.distribute(
            listOf(job("j1", "a", JobPriority.HIGH, 1), job("j2", "a", seq = 2), job("j3", "a", seq = 3), job("jx", "a", seq = 4)),
            printers, needs
        )
        assertEquals(listOf("j1", "j2", "j3"), d.assignments.map { it.jobId }.sorted())
        assertEquals(d.assignments.size, d.assignments.map { it.jobId }.distinct().size)
        assertTrue(d.assignments.single { it.jobId == "j3" }.printerId != "mono")
        assertEquals(listOf("jx"), d.unassigned)
        assertTrue(d.reasons.any { it.code == "NO_PRINTER_FOR_jx" })
        assertTrue(d.assignments.map { it.printerId }.toSet().size >= 2)
        assertNotNull(d.assignments.first().finishInMs)
    }

    @Test
    fun `row 33-6 state, printer, priority, schedule, removal and automatic decisions are all audited`() {
        val before = listOf(job("j1", "a"), job("j2", "a", seq = 2))
        val after = listOf(
            job("j1", "b", JobPriority.HIGH).copy(state = QueuedJobState.PAUSED, notBeforeMs = 5L),
            job("j3", "a", seq = 3)
        )
        val kinds = PrintQueueHealth.audit(before, after, 99L).map { it.kind to it.jobId }.toSet()
        assertTrue(("STATE" to "j1") in kinds)
        assertTrue(("PRINTER" to "j1") in kinds)
        assertTrue(("PRIORITY" to "j1") in kinds)
        assertTrue(("SCHEDULE" to "j1") in kinds)
        assertTrue(("REMOVED" to "j2") in kinds)
        assertTrue(("ENQUEUED" to "j3") in kinds)
        val auto = PrintQueueHealth.automaticDecision(99L, "j1", "assigned to b", listOf("QUEUE", "PROTOCOL"))
        assertEquals("AUTOMATIC_DECISION", auto.kind)
        assertEquals(99L, auto.atMs)
        assertTrue(auto.detail.contains("assigned to b"))
        assertTrue(auto.detail.contains("reasons=QUEUE,PROTOCOL"))
    }
}
