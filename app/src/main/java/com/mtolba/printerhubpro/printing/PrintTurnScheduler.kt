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
        val jobId = java.util.UUID.randomUUID().toString()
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

    fun waitingCount(printerId: String): Int = synchronized(lock) {
        queue.snapshot(printerId.ifBlank { "unknown" }).count { it.state == QueuedJobState.QUEUED }
    }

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
