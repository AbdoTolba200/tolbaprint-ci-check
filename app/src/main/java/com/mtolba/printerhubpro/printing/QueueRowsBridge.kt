package com.mtolba.printerhubpro.printing

/**
 * 33.1 bridge for the queue screen. Pure: the host handler passes in the live jobs and what it
 * knows, and gets back plain maps that serialise to JSON as they are. Written, not compiled, not run.
 *
 * Apply order: after B5 batch 5 (QueueRowModel lives in PrintBatch5.kt).
 */
object QueueRowsBridge {
    /** Map keys, identical to the [QueueRowModel] field names. */
    val KEYS = listOf(
        "jobId", "printerId", "printerName", "state", "priority", "createdAtMs", "startedAtMs",
        "lastProgressAtMs", "progressPercent", "startsInMs", "finishesInMs", "estimateConfidence"
    )

    /**
     * Running jobs first, then by priority (high first), then by the queue's own order.
     * [progress] is jobId to (completedUnits, totalUnits); a job without an entry has unknown progress.
     * [waits] are PrintQueueScheduler's estimates; a job without one has UNKNOWN confidence.
     */
    fun rows(
        jobs: List<QueuedJob>,
        printerNames: Map<String, String> = emptyMap(),
        progress: Map<String, Pair<Int, Int>> = emptyMap(),
        waits: List<PrintQueueScheduler.WaitEstimate> = emptyList()
    ): List<QueueRowModel> {
        val waitById = waits.associateBy { it.jobId }
        return jobs
            .sortedWith(
                compareBy<QueuedJob> { if (it.state == QueuedJobState.RUNNING) 0 else 1 }
                    .thenByDescending { it.priority.rank }
                    .thenBy { it.enqueuedSeq }
            )
            .map { job ->
                val p = progress[job.id]
                QueueRowModel.of(job, printerNames[job.printerId], p?.first, p?.second, waitById[job.id])
            }
    }

    /** Same rows as JSON-ready maps: String, Long, Int or null values only. */
    fun toMaps(rows: List<QueueRowModel>): List<Map<String, Any?>> = rows.map { r ->
        linkedMapOf<String, Any?>(
            "jobId" to r.jobId,
            "printerId" to r.printerId,
            "printerName" to r.printerName,
            "state" to r.state,
            "priority" to r.priority,
            "createdAtMs" to r.createdAtMs,
            "startedAtMs" to r.startedAtMs,
            "lastProgressAtMs" to r.lastProgressAtMs,
            "progressPercent" to r.progressPercent,
            "startsInMs" to r.startsInMs,
            "finishesInMs" to r.finishesInMs,
            "estimateConfidence" to r.estimateConfidence
        )
    }

    /** The one call for a getQueueRows handler. */
    fun queueRows(
        jobs: List<QueuedJob>,
        printerNames: Map<String, String> = emptyMap(),
        progress: Map<String, Pair<Int, Int>> = emptyMap(),
        waits: List<PrintQueueScheduler.WaitEstimate> = emptyList()
    ): List<Map<String, Any?>> = toMaps(rows(jobs, printerNames, progress, waits))
}
