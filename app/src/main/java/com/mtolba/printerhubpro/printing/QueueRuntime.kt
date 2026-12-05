package com.mtolba.printerhubpro.printing

import java.util.concurrent.ConcurrentHashMap

/**
 * Spec 33: the one owner of the queue's scheduler for the whole process.
 *
 * There is no DI graph and four surfaces each build a PrinterRepository, so nothing per-repository can own this.
 * A Kotlin `object` is one instance per process, and every PrinterRepository already reaches the one
 * [PrintJobQueue] through `PrintJobQueueHolder`; that holder builds the queue with [scheduler] from here. So the
 * activity, MainActivity, the print service and the live-status service all schedule through the same instance.
 *
 * Restart: the queue is in memory and so is this. A new process starts with an empty queue and an empty
 * [durationsMs]; nothing is persisted, and a job that comes back through the interrupted-send path is enqueued
 * afresh with no estimate, so its wait is shown as UNKNOWN. With no durations the scheduler orders exactly as the
 * queue's own ordering does (priority, then notBefore, then arrival), so an empty ledger changes no behaviour.
 */
object QueueRuntime {
    /** Expected duration by job id. Read live by [scheduler]; a missing entry is unknown, not zero. */
    val durationsMs: ConcurrentHashMap<String, Long> = ConcurrentHashMap()

    val scheduler: PrintQueueScheduler = PrintQueueScheduler(estimatedDurationMs = durationsMs)

    /**
     * What the app's queue path can actually do for a job today: cancel. There is no bridge method for pausing,
     * re-prioritising or scheduling a queued job, so those are reported as unsupported instead of offered.
     */
    val supportedOperations: Set<PrintQueueScheduler.Operation> = setOf(PrintQueueScheduler.Operation.CANCEL)

    fun recordDuration(jobId: String, durationMs: Long) {
        if (jobId.isNotBlank() && durationMs > 0L) durationsMs[jobId] = durationMs
    }

    fun forget(jobId: String) {
        durationsMs.remove(jobId)
    }

    /** Wait estimates for every printer that has a job in [jobs], from the shared scheduler. */
    fun waits(jobs: List<QueuedJob>, nowMs: Long): List<PrintQueueScheduler.WaitEstimate> =
        jobs.map { it.printerId }.distinct().flatMap { printerId ->
            val running = jobs.firstOrNull { it.printerId == printerId && it.state == QueuedJobState.RUNNING }
            scheduler.estimateWaits(printerId, running, jobs, nowMs)
        }

    fun rows(
        jobs: List<QueuedJob>,
        printerNames: Map<String, String>,
        percents: Map<String, Int>,
        nowMs: Long
    ): List<QueueRowModel> = QueueRowsBridge.rows(
        jobs = jobs,
        printerNames = printerNames,
        progress = percents.mapValues { it.value.coerceIn(0, 100) to 100 },
        waits = waits(jobs, nowMs)
    )

    /** The getQueueRows answer: rows the Dart QueueRowVm reads, plus the operations this path cannot honour (33.3). */
    fun queueRowsPayload(
        jobs: List<QueuedJob>,
        printerNames: Map<String, String>,
        percents: Map<String, Int>,
        nowMs: Long
    ): Map<String, Any?> = mapOf(
        "ok" to true,
        "rows" to QueueRowsBridge.toMaps(rows(jobs, printerNames, percents, nowMs)),
        "unsupportedOperations" to PrintQueueScheduler.Operation.values().mapNotNull { op ->
            scheduler.canPerform(op, supportedOperations)?.let { reason ->
                mapOf("operation" to op.name, "code" to reason.code)
            }
        }
    )

    /**
     * Progress percent by job id from the repository's own queue rows (keys "id" and "percent"), so the
     * percentage keeps coming from the one source that already computes it. A row without both is skipped,
     * which leaves that job's progress unknown rather than 0.
     */
    fun percentsFrom(legacyQueueRows: Map<String, Any?>): Map<String, Int> {
        val rows = legacyQueueRows["rows"] as? List<*> ?: return emptyMap()
        val out = HashMap<String, Int>()
        for (row in rows) {
            val m = row as? Map<*, *> ?: continue
            val id = m["id"] as? String ?: continue
            val percent = (m["percent"] as? Number)?.toInt() ?: continue
            out[id] = percent
        }
        return out
    }
}
