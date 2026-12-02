package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.printing.CheckpointStage
import com.mtolba.printerhubpro.printing.JobCheckpoint
import com.mtolba.printerhubpro.printing.JobPriority
import com.mtolba.printerhubpro.printing.PrintQueueHealth
import com.mtolba.printerhubpro.printing.PrintQueueHealthController
import com.mtolba.printerhubpro.printing.QueuedJob
import com.mtolba.printerhubpro.printing.QueuedJobState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 33.5: the digest must not let one kind of "queued job" stand in for another. Each test pins
 * one of the five, and the two that could be confused for good news - HEALTHY-with-nothing-measured
 * and a checkpoint the queue does not hold - are pinned hardest.
 */
class QueueHealthDigestTest {
    private val now = 100_000L

    private fun job(
        id: String,
        state: QueuedJobState,
        printerId: String = "p1",
        startedAtMs: Long? = null,
        lastProgressAtMs: Long? = null,
        attempts: Int? = 0
    ) = QueuedJob(
        id = id,
        printerId = printerId,
        priority = JobPriority.NORMAL,
        notBeforeMs = 0L,
        enqueuedSeq = 1L,
        state = state,
        enqueuedAtMs = now - 60_000L,
        startedAtMs = startedAtMs,
        lastProgressAtMs = lastProgressAtMs,
        attempts = attempts
    )

    private fun report(
        rows: List<PrintQueueHealth.HealthReport>,
        unmeasured: Set<String> = emptySet(),
        attemptsUnknown: Set<String> = emptySet()
    ) = PrintQueueHealthController.Report(
        atMs = now,
        health = rows,
        audit = emptyList(),
        measuredFromStart = emptySet(),
        unmeasured = unmeasured,
        attemptsUnknown = attemptsUnknown,
        probeUnreachable = emptySet(),
        pollUnreachable = emptySet()
    )

    private fun row(id: String, health: PrintQueueHealth.Health, detail: String = "") =
        PrintQueueHealth.HealthReport(id, health, detail)

    @Test
    fun `running with progress is the only moving kind`() {
        val jobs = listOf(job("a", QueuedJobState.RUNNING, startedAtMs = now - 5_000L, lastProgressAtMs = now - 1_000L))
        val lines = QueueHealthDigest.digest(
            report(listOf(row("a", PrintQueueHealth.Health.HEALTHY))), jobs, emptyList(), now
        )
        assertEquals(QueueHealthDigest.Kind.MOVING, lines.single().kind)
    }

    @Test
    fun `running with no progress record has not moved`() {
        val jobs = listOf(job("a", QueuedJobState.RUNNING, startedAtMs = now - 600_000L))
        val lines = QueueHealthDigest.digest(
            report(listOf(row("a", PrintQueueHealth.Health.NO_PROGRESS_RECORDED, "silent"))), jobs, emptyList(), now
        )
        assertEquals(QueueHealthDigest.Kind.NOT_MOVED, lines.single().kind)
        assertEquals("silent", lines.single().detail)
    }

    @Test
    fun `healthy with nothing to measure is unmeasured, never moving`() {
        val jobs = listOf(job("a", QueuedJobState.RUNNING))
        val lines = QueueHealthDigest.digest(
            report(listOf(row("a", PrintQueueHealth.Health.HEALTHY)), unmeasured = setOf("a")), jobs, emptyList(), now
        )
        assertEquals(QueueHealthDigest.Kind.UNMEASURED, lines.single().kind)
    }

    @Test
    fun `queued is not started, not moving`() {
        val jobs = listOf(job("a", QueuedJobState.QUEUED))
        val lines = QueueHealthDigest.digest(
            report(listOf(row("a", PrintQueueHealth.Health.HEALTHY))), jobs, emptyList(), now
        )
        assertEquals(QueueHealthDigest.Kind.NOT_STARTED, lines.single().kind)
    }

    @Test
    fun `finished jobs are not reported at all`() {
        val jobs = listOf(job("a", QueuedJobState.DONE))
        val lines = QueueHealthDigest.digest(
            report(listOf(row("a", PrintQueueHealth.Health.HEALTHY))), jobs, emptyList(), now
        )
        assertTrue(lines.isEmpty())
    }

    @Test
    fun `checkpoint the queue does not hold is called out once it is past the grace window`() {
        val checkpoint = JobCheckpoint(
            idempotencyKey = "k1",
            printerId = "p1",
            stage = CheckpointStage.SENDING,
            attempt = 1,
            updatedAtMs = now - 60_000L
        )
        val lines = QueueHealthDigest.digest(report(emptyList()), emptyList(), listOf(checkpoint), now)
        assertEquals(QueueHealthDigest.Kind.CHECKPOINT_WITHOUT_QUEUE_ENTRY, lines.single().kind)
        assertEquals("k1", lines.single().jobId)
    }

    @Test
    fun `a checkpoint still inside the grace window is a submission in flight, not an orphan`() {
        val checkpoint = JobCheckpoint(
            idempotencyKey = "k1",
            printerId = "p1",
            stage = CheckpointStage.SENDING,
            attempt = 1,
            updatedAtMs = now - 2_000L
        )
        val lines = QueueHealthDigest.digest(report(emptyList()), emptyList(), listOf(checkpoint), now)
        assertTrue(lines.isEmpty())
    }

    @Test
    fun `interrupted uncertain waits for the user and is not an orphan`() {
        val checkpoint = JobCheckpoint(
            idempotencyKey = "k1",
            printerId = "p1",
            stage = CheckpointStage.INTERRUPTED_UNCERTAIN,
            attempt = 1,
            updatedAtMs = now - 3_600_000L
        )
        val lines = QueueHealthDigest.digest(report(emptyList()), emptyList(), listOf(checkpoint), now)
        assertTrue(lines.isEmpty())
    }

    @Test
    fun `a checkpoint the queue does hold is not an orphan`() {
        val checkpoint = JobCheckpoint(
            idempotencyKey = "a",
            printerId = "p1",
            stage = CheckpointStage.SENDING,
            attempt = 1,
            updatedAtMs = now - 60_000L
        )
        val jobs = listOf(job("a", QueuedJobState.RUNNING, startedAtMs = now - 50_000L, lastProgressAtMs = now - 1_000L))
        val lines = QueueHealthDigest.digest(
            report(listOf(row("a", PrintQueueHealth.Health.HEALTHY))), jobs, listOf(checkpoint), now
        )
        assertEquals(listOf(QueueHealthDigest.Kind.MOVING), lines.map { it.kind })
    }

    @Test
    fun `a job on a printer that never reported is unmeasured, never lost`() {
        val jobs = listOf(job("a", QueuedJobState.RUNNING, printerId = "p9", startedAtMs = now - 5_000L, lastProgressAtMs = now - 1_000L))
        val lines = QueueHealthDigest.digest(
            report = report(listOf(row("a", PrintQueueHealth.Health.HEALTHY))),
            jobs = jobs,
            activeCheckpoints = emptyList(),
            nowMs = now,
            neverReportedPrinters = setOf("p9")
        )
        assertEquals(QueueHealthDigest.Kind.UNMEASURED, lines.single().kind)
        assertTrue(lines.single().detail.contains("never reported"))
    }

    @Test
    fun `a probe that ran and failed still says lost, even on a printer that never reported`() {
        val jobs = listOf(job("a", QueuedJobState.RUNNING, printerId = "p9", startedAtMs = now - 5_000L))
        val lines = QueueHealthDigest.digest(
            report = report(listOf(row("a", PrintQueueHealth.Health.LOST_CONNECTION, "probe failed"))),
            jobs = jobs,
            activeCheckpoints = emptyList(),
            nowMs = now,
            neverReportedPrinters = setOf("p9")
        )
        assertEquals(QueueHealthDigest.Kind.NOT_MOVED, lines.single().kind)
        assertEquals("probe failed", lines.single().detail)
    }
}
