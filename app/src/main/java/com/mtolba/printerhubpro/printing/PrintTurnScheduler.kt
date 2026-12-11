package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the queue persists about a waiting job. Metadata only. */
data class WaitingJobInfo(val submissionKey: String, val printerId: String, val kind: String)

/** Called only for jobs that actually have to wait. Failures here never block printing. */
interface WaitingJobObserver {
    suspend fun onWaiting(jobId: String, info: WaitingJobInfo)
    suspend fun onLeftQueue(jobId: String)
}

/**
 * Spec 29/33 wiring: gives each printer a serial lane on top of [PrintJobQueue]. A caller
 * suspends until it is its turn (priority, then arrival order), runs [block], and releases
 * the lane even on failure or cancellation. Nothing here sends or retries anything.
 *
 * This is a fairness lock, not a queue of record: its list is the waiting line for the lock, and the
 * job's state lives in the queue the caller keeps. It holds no progress, no retry count and no
 * persistence of its own beyond the crash note the observer writes.
 */
class PrintTurnScheduler(
    private val queue: PrintJobQueue,
    private val observer: WaitingJobObserver? = null,
    /**
     * Whether [printerId] is held back right now. Asked before a turn is completed, so a freeze set while a job waits
     * for its turn holds the lane. It reads the process-wide queue's freeze state, which this lane's own queue never
     * carries. A failure here counts as not held: persistence or lookup trouble must never stop a print.
     */
    private val isHeld: (printerId: String) -> Boolean = { false },
    /**
     * True for a submission the user has explicitly confirmed to resend. Such a job was let in past a freeze at the send
     * entry on purpose, so while one waits on a lane the freeze does not hold that lane.
     */
    private val bypassHold: (submissionKey: String) -> Boolean = { false },
    /**
     * Whether [jobId] is paused right now, asked of the process-wide queue - the one that carries the pause.
     *
     * Asked after the lane has picked the next job and before its turn is completed, because the pause lives in
     * the process-wide queue while this lane's entry for the same job is still QUEUED here. Without this
     * question the hold was a record the turn-taking never asked, and a job the person held printed. A failure
     * here counts as not held, for the same reason [isHeld] does: persistence trouble must never stop a print.
     */
    private val isJobHeld: (jobId: String) -> Boolean = { false },
    /** How often a waiting job re-asks whether its turn can start; this is how an unfreeze or a lapsed freeze is noticed. */
    private val pollMs: Long = 250L
) {
    private val lock = Any()
    private val turns = HashMap<String, CompletableDeferred<Unit>>()
    private val bypassing = HashMap<String, String>()

    companion object {
        /**
         * The lane's own queue, named so the split is visible at the one place it is built. It is a fairness lock for
         * the turn order, NOT the process-wide queue (PrintJobQueueHolder.queue): it carries no scheduler, no pause and
         * no freeze state. Freezes reach the lane only through [isHeld].
         */
        fun newLaneQueue(): PrintJobQueue = PrintJobQueue()
    }

    suspend fun <T> run(
        printerId: String,
        priority: JobPriority = JobPriority.NORMAL,
        info: WaitingJobInfo? = null,
        block: suspend () -> T
    ): T {
        val lane = printerId.ifBlank { "unknown" }
        // One id everywhere: the submission key the guard, the journal and the crash note already
        // use. A random id here would make a lane entry unjoinable to any of them.
        val jobId = info?.submissionKey?.takeIf { it.isNotBlank() }
            ?: java.util.UUID.randomUUID().toString()
        val turn = CompletableDeferred<Unit>()
        synchronized(lock) {
            check(queue.enqueue(jobId, lane, priority)) { "could not enqueue print job" }
            turns[jobId] = turn
            if (info != null && safelyBool { bypassHold(info.submissionKey) }) bypassing[jobId] = lane
        }
        pump(lane)
        var recorded = false
        if (!turn.isCompleted && info != null) {
            recorded = safely { observer?.onWaiting(jobId, info) } && observer != null
        }
        try {
            // Re-ask on a short beat: a held lane completes no turn, and nothing else calls pump when a freeze is
            // lifted or lapses on its own.
            while (!turn.isCompleted) {
                withTimeoutOrNull(pollMs) { turn.await() }
                if (!turn.isCompleted) pump(lane)
            }
            turn.await()
        } catch (c: CancellationException) {
            release(jobId, lane)
            if (recorded) withContext(NonCancellable) { safely { observer?.onLeftQueue(jobId) } }
            throw c
        }
        if (recorded) safely { observer?.onLeftQueue(jobId) }
        try {
            return block()
        } finally {
            release(jobId, lane)
        }
    }

    /**
     * How many jobs are waiting for this printer's turn: the queue's QUEUED entries for that printer,
     * and nothing else. Kept here because this is where the lane asks, and answered by the queue,
     * which holds the entries.
     *
     * No production code calls it: the lane report that will ask this question is still to be built,
     * so this is in-code with no caller rather than a wired path. Its arithmetic is pinned by
     * PrintJobQueueWaitingCountTest, which calls both this and the queue's own method - an earlier
     * version of this comment claimed five call sites in two test files, and there were none.
     */
    fun waitingCount(printerId: String): Int = queue.waitingCount(printerId.ifBlank { "unknown" })

    private suspend fun safely(action: suspend () -> Unit): Boolean = try {
        action(); true
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        false // persistence trouble must never stop a print
    }

    private fun safelyBool(check: () -> Boolean): Boolean = try { check() } catch (_: Throwable) { false }

    private fun release(jobId: String, lane: String) {
        synchronized(lock) {
            turns.remove(jobId)
            bypassing.remove(jobId)
            if (queue.get(jobId)?.state == QueuedJobState.RUNNING) queue.complete(jobId) else queue.cancel(jobId)
            queue.purgeFinished()
        }
        pump(lane)
    }

    private fun pump(lane: String) {
        synchronized(lock) {
            if (safelyBool { isHeld(lane) } && bypassing.values.none { it == lane }) return
            val next = queue.takeNext(lane) ?: return
            // A held job does not take its turn. It goes back in line, at the position it already had, and the
            // waiting job's own re-ask (pollMs) notices when the hold is released.
            if (safelyBool { isJobHeld(next.id) }) {
                queue.returnToQueue(next.id)
                return
            }
            turns[next.id]?.complete(Unit)
        }
    }
}
