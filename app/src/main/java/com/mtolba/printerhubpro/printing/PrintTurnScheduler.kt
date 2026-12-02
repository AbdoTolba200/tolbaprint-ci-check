package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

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
    private val queue: PrintJobQueue = PrintJobQueue(),
    private val observer: WaitingJobObserver? = null
) {
    private val lock = Any()
    private val turns = HashMap<String, CompletableDeferred<Unit>>()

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
        }
        pump(lane)
        var recorded = false
        if (!turn.isCompleted && info != null) {
            recorded = safely { observer?.onWaiting(jobId, info) } && observer != null
        }
        try {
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

    private fun release(jobId: String, lane: String) {
        synchronized(lock) {
            turns.remove(jobId)
            if (queue.get(jobId)?.state == QueuedJobState.RUNNING) queue.complete(jobId) else queue.cancel(jobId)
            queue.purgeFinished()
        }
        pump(lane)
    }

    private fun pump(lane: String) {
        synchronized(lock) {
            val next = queue.takeNext(lane) ?: return
            turns[next.id]?.complete(Unit)
        }
    }
}
