package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Spec 29/33 wiring: gives each printer a serial lane on top of [PrintJobQueue]. A caller
 * suspends until it is its turn (priority, then arrival order), runs [block], and releases
 * the lane even on failure or cancellation. Nothing here sends or retries anything.
 */
class PrintTurnScheduler(private val queue: PrintJobQueue = PrintJobQueue()) {
    private val lock = Any()
    private val turns = HashMap<String, CompletableDeferred<Unit>>()

    suspend fun <T> run(
        printerId: String,
        priority: JobPriority = JobPriority.NORMAL,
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
        try {
            turn.await()
        } catch (c: CancellationException) {
            release(jobId, lane)
            throw c
        }
        try {
            return block()
        } finally {
            release(jobId, lane)
        }
    }

    fun waitingCount(printerId: String): Int = synchronized(lock) {
        queue.snapshot(printerId.ifBlank { "unknown" }).count { it.state == QueuedJobState.QUEUED }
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
