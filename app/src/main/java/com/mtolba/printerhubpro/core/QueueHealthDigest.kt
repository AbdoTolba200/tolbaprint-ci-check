package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.printing.CheckpointStage
import com.mtolba.printerhubpro.printing.JobCheckpoint
import com.mtolba.printerhubpro.printing.PrintQueueHealth
import com.mtolba.printerhubpro.printing.PrintQueueHealthController
import com.mtolba.printerhubpro.printing.QueuedJob
import com.mtolba.printerhubpro.printing.QueuedJobState

/**
 * Spec 33.5: the three different things "a job we are tracking" can mean, kept apart.
 *
 * A queue snapshot alone cannot tell them apart, and neither can the journal alone:
 *
 * - [Kind.MOVING] - the job is RUNNING and progress was recorded recently. This is the only kind
 *   that may be shown as work in progress.
 * - [Kind.NOT_MOVED] - the job is RUNNING and the health report says something is wrong: no progress
 *   record, a retry loop, or a printer that cannot be reached. It is running as far as the queue
 *   knows, and nothing has moved.
 * - [Kind.NOT_STARTED] - the job is QUEUED. Nothing has started it. That is not a stall and it is
 *   not progress; it is a job waiting its turn.
 * - [Kind.UNMEASURED] - the job is RUNNING and there is no time to measure a silence from. The
 *   health report calls this HEALTHY because it has nothing to compare; it must not be read as
 *   "moving", and this kind is how a caller keeps the two apart.
 * - [Kind.CHECKPOINT_WITHOUT_QUEUE_ENTRY] - the journal holds a live checkpoint the queue has never
 *   heard of. The queue is a live view and the journal is the durable record, so this is not an
 *   error on its own: it is what a process restart leaves behind, and it is the one case where a
 *   job that the durable record says is in flight appears nowhere in the queue at all.
 *
 * Nothing here decides what to show or how long is too long; the caller passes its own grace window
 * and takes back lines it can act on.
 */
object QueueHealthDigest {

    enum class Kind { MOVING, NOT_MOVED, NOT_STARTED, UNMEASURED, CHECKPOINT_WITHOUT_QUEUE_ENTRY }

    data class Line(
        val jobId: String,
        val printerId: String,
        val kind: Kind,
        /** The health row this came from, or null for a checkpoint the queue does not hold. */
        val health: PrintQueueHealth.Health?,
        val detail: String
    )

    /**
     * @param report what [PrintQueueHealthController] just said about [jobs]
     * @param jobs the snapshot the report was taken over
     * @param activeCheckpoints every checkpoint still in flight, from the journal
     * @param nowMs the clock reading the report was taken at
     * @param orphanGraceMs how long a checkpoint may be missing from the queue before it is called
     *        out. A submission writes its checkpoint and enters the queue inside one call, so a
     *        checkpoint younger than this is not evidence of anything; the caller chooses the window
     *        because it knows how long that call can take.
     * @param neverReportedPrinters printers that have never reported their state at all. A job on one
     *        of these is not a job whose connection was lost - nothing was ever known about it - so
     *        it comes back [Kind.UNMEASURED] whatever the health row says, unless the row is a real
     *        probe failure, which is a fact this cycle measured.
     */
    fun digest(
        report: PrintQueueHealthController.Report,
        jobs: List<QueuedJob>,
        activeCheckpoints: List<JobCheckpoint>,
        nowMs: Long,
        orphanGraceMs: Long = 30_000L,
        neverReportedPrinters: Set<String> = emptySet()
    ): List<Line> {
        val byId = jobs.associateBy { it.id }
        val lines = mutableListOf<Line>()
        report.health.forEach { row ->
            val job = byId[row.jobId] ?: return@forEach
            val kind = when {
                job.state == QueuedJobState.QUEUED -> Kind.NOT_STARTED
                job.state != QueuedJobState.RUNNING -> return@forEach
                row.health != PrintQueueHealth.Health.HEALTHY -> Kind.NOT_MOVED
                // A printer that has never reported anything cannot lose a connection it never had.
                // Calling that LOST_CONNECTION sends the user looking for a cable that was never
                // plugged in, so the row is downgraded to what is actually known: nothing.
                job.printerId in neverReportedPrinters -> Kind.UNMEASURED
                // HEALTHY with nothing to measure from means nothing was measured, not that the job
                // moved. The controller already separates these ids; this is where they stay apart.
                row.jobId in report.unmeasured -> Kind.UNMEASURED
                else -> Kind.MOVING
            }
            val detail = if (kind == Kind.UNMEASURED && job.printerId in neverReportedPrinters) {
                "the printer has never reported its state; nothing is known about this job"
            } else {
                row.detail
            }
            lines += Line(row.jobId, job.printerId, kind, row.health, detail)
        }
        val queueIds = byId.keys
        activeCheckpoints.forEach { checkpoint ->
            // UNKNOWN is not an orphan: it is waiting for a decision from the user and the queue is
            // not supposed to hold it. Reporting it here would turn a deliberate state into a fault
            // every cycle. Since spec 34.1's single uncertain state, one constant covers every cause
            // (app died mid-send, printer purged the job, status unreadable), so this one skip is the
            // whole of that rule rather than a list that can fall behind.
            if (checkpoint.stage == CheckpointStage.UNKNOWN) return@forEach
            if (checkpoint.stage.terminal) return@forEach
            if (checkpoint.idempotencyKey in queueIds) return@forEach
            if (nowMs - checkpoint.updatedAtMs < orphanGraceMs) return@forEach
            lines += Line(
                jobId = checkpoint.idempotencyKey,
                printerId = checkpoint.printerId,
                kind = Kind.CHECKPOINT_WITHOUT_QUEUE_ENTRY,
                health = null,
                detail = "checkpoint is ${checkpoint.stage} since ${(nowMs - checkpoint.updatedAtMs) / 1000}s and the queue holds no entry for it"
            )
        }
        return lines
    }
}
