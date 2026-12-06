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
    /**
     * 33.3: what this path can actually do to a queued job. CANCEL was the only one until the user's own
     * hold existed; PAUSE is now performed here too - [PrintJobQueue.holdJob] and
     * [PrintJobQueue.releaseJob] stop one waiting job and start it again - so it is declared instead of
     * being offered as a refusal the user cannot act on.
     */
    val supportedOperations: Set<PrintQueueScheduler.Operation> = setOf(
        PrintQueueScheduler.Operation.CANCEL,
        PrintQueueScheduler.Operation.PAUSE
    )

    /** Why a printer's queued jobs are not starting. [reason] is the text the freezer gave, or null. */
    data class PrinterHold(val kind: String, val reason: String?)

    /** Frozen beats paused; a printer with neither is absent from the map. */
    fun holdsFor(queue: PrintJobQueue, jobs: List<QueuedJob>): Map<String, PrinterHold> =
        jobs.map { it.printerId }.distinct().mapNotNull { printerId ->
            when {
                queue.isPrinterFrozen(printerId) -> printerId to PrinterHold("FROZEN", queue.freezeReason(printerId))
                queue.isPrinterPaused(printerId) -> printerId to PrinterHold("PAUSED", null)
                else -> null
            }
        }.toMap()

    fun recordDuration(jobId: String, durationMs: Long) {
        if (jobId.isNotBlank() && durationMs > 0L) durationsMs[jobId] = durationMs
    }

    fun forget(jobId: String) {
        durationsMs.remove(jobId)
    }

    // ---- 33.2 where estimates come from -----------------------------------------------------------
    //
    // A job has no duration of its own before it has run, so a per-job ledger alone leaves every waiting job unknown.
    // What the queue can measure is how long a send held a printer: from the moment the queue marked it RUNNING (after
    // markSending) to the moment the submission returned. That is SEND time, not print time. The lane serialises sends
    // per printer, so the average of a printer's recent successful sends is an honest estimate of when the next send to
    // that printer can start. Failed sends are not sampled (their duration is a timeout, not a send). Nothing is
    // persisted: a restart clears the samples and the rows go back to "wait not estimated".

    private const val SAMPLE_WINDOW = 5
    private val sendSamples = HashMap<String, ArrayDeque<Long>>()

    /** A successful send to [printerId] held the printer for [durationMs]. Blank ids and non-positive times are ignored. */
    fun recordSendFinished(printerId: String, durationMs: Long) {
        if (printerId.isBlank() || durationMs <= 0L) return
        synchronized(sendSamples) {
            val q = sendSamples.getOrPut(printerId) { ArrayDeque() }
            q.addLast(durationMs)
            while (q.size > SAMPLE_WINDOW) q.removeFirst()
        }
    }

    /** How many recent sends the estimate for [printerId] stands on; 0 means none has finished since the app started. */
    fun sendSampleCount(printerId: String): Int = synchronized(sendSamples) { sendSamples[printerId]?.size ?: 0 }

    private fun averageSendMs(printerId: String): Long? = synchronized(sendSamples) {
        val q = sendSamples[printerId]?.takeIf { it.isNotEmpty() } ?: return null
        q.sum() / q.size
    }

    fun resetSendSamples() = synchronized(sendSamples) { sendSamples.clear() }

    /**
     * The duration to use per job id: a job's own recorded duration wins; a job without one gets its printer's recent
     * average send time; a RUNNING job gets what is left of that average, and none once it has run past it (it is
     * taking longer than usual, so the jobs behind it stay unknown instead of "starting now").
     */
    fun durationsFor(jobs: List<QueuedJob>, nowMs: Long): Map<String, Long> {
        val out = HashMap<String, Long>(durationsMs)
        jobs.forEach { job ->
            if (out.containsKey(job.id)) return@forEach
            val avg = averageSendMs(job.printerId) ?: return@forEach
            if (job.state == QueuedJobState.RUNNING) {
                val remaining = avg - (nowMs - (job.startedAtMs ?: return@forEach))
                if (remaining > 0L) out[job.id] = remaining
            } else if (job.state == QueuedJobState.QUEUED) {
                out[job.id] = avg
            }
        }
        return out
    }

    /** Wait estimates for every printer that has a job in [jobs]. Pure over [jobs], [durationsFor] and [nowMs]. */
    fun waits(jobs: List<QueuedJob>, nowMs: Long): List<PrintQueueScheduler.WaitEstimate> {
        val estimator = PrintQueueScheduler(estimatedDurationMs = durationsFor(jobs, nowMs))
        return jobs.map { it.printerId }.distinct().flatMap { printerId ->
            val running = jobs.firstOrNull { it.printerId == printerId && it.state == QueuedJobState.RUNNING }
            estimator.estimateWaits(printerId, running, jobs, nowMs)
        }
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
        nowMs: Long,
        holds: Map<String, PrinterHold> = emptyMap(),
        /** The user's own holds, by job id. A hold the user set is not a printer pause and must not read as one. */
        jobHolds: Map<String, String> = emptyMap()
    ): Map<String, Any?> = mapOf(
        "ok" to true,
        // holdKind/holdReason say why a queued job is not starting (34.13): the printer is frozen or paused.
        // Null means no hold is recorded, never "no reason".
        "rows" to QueueRowsBridge.toMaps(rows(jobs, printerNames, percents, nowMs)).map { row ->
            val hold = holds[row["printerId"]]
            // estimateBasisSends: how many recent sends to this printer the wait stands on. 0 says no send has finished
            // since the app started, which is why the wait is not estimated. Null when the job has its own duration.
            val own = (row["jobId"] as? String)?.let { durationsMs.containsKey(it) } == true
            val rowJobId = row["jobId"] as? String
            row + mapOf(
                "holdKind" to hold?.kind,
                "holdReason" to hold?.reason,
                // heldByUser/heldReason: a job the user stopped, with their own reason, so the row can say
                // why it is not moving and offer the release. Null means no user hold, never "no reason".
                "heldByUser" to (rowJobId != null && jobHolds.containsKey(rowJobId)),
                "heldReason" to rowJobId?.let { jobHolds[it] },
                "estimateBasisSends" to if (own) null else sendSampleCount(row["printerId"] as String)
            )
        },
        "unsupportedOperations" to PrintQueueScheduler.Operation.values().mapNotNull { op ->
            scheduler.canPerform(op, supportedOperations)?.let { reason ->
                // The reason text goes with the code: a refusal the user cannot read is a button that silently vanished.
                mapOf("operation" to op.name, "code" to reason.code, "reason" to reason.textAr)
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

    // ---- 33.5 queue health ---------------------------------------------------------------------

    /** One health line as the digest produced it, kept as plain strings so this owner depends on no digest type. */
    data class HealthLine(
        val jobId: String,
        val printerId: String,
        val kind: String,
        val health: String?,
        val detail: String
    )

    /** What the last health pass said, and when. Immutable: readers never see a half-written pass. */
    data class HealthSnapshot(val atMs: Long, val lines: List<HealthLine>, val attemptsUnknown: Set<String>)

    @Volatile
    private var lastHealth: HealthSnapshot? = null

    /** Called by the repository's health pass each cycle, so the report is kept and not only logged. */
    fun publishHealth(atMs: Long, lines: List<HealthLine>, attemptsUnknown: Set<String>) {
        lastHealth = HealthSnapshot(atMs, lines.toList(), attemptsUnknown.toSet())
    }

    internal fun resetHealth() {
        lastHealth = null
    }

    /**
     * The getQueueHealth answer. Before the first pass it is ok=false with NOT_MEASURED_YET: no pass has run, which is
     * not the same as a healthy queue and is never worded as one.
     */
    fun healthPayload(): Map<String, Any?> {
        val snap = lastHealth ?: return mapOf(
            "ok" to false,
            "code" to "NOT_MEASURED_YET",
            "message" to "No queue health pass has run yet."
        )
        return mapOf(
            "ok" to true,
            "atMs" to snap.atMs,
            "lines" to snap.lines.map {
                mapOf(
                    "jobId" to it.jobId,
                    "printerId" to it.printerId,
                    "kind" to it.kind,
                    "health" to it.health,
                    "detail" to it.detail
                )
            },
            "attemptsUnknown" to snap.attemptsUnknown.toList()
        )
    }

    // ---- 33.4 distribution (a suggestion, never a move) ----------------------------------------

    /**
     * Which printer each waiting job would go to under [PrintQueueScheduler.distribute]. Only jobs whose needs were
     * recorded are distributed; a job with no recorded needs is listed in `needsNotRecorded` and given no printer,
     * because an empty JobNeeds constrains nothing and would suggest, say, a colour job to a mono printer.
     * Nothing is moved or sent: this answers a question and the queue is untouched.
     */
    fun distributionPayload(
        waiting: List<QueuedJob>,
        printers: List<PrinterSnapshot>,
        needsByJob: Map<String, JobNeeds>
    ): Map<String, Any?> {
        val queued = waiting.filter { it.state == QueuedJobState.QUEUED }
        val known = queued.filter { it.id in needsByJob }
        val missing = queued.filter { it.id !in needsByJob }.map { it.id }
        val names = printers.associate { it.printerId to it.displayName }
        val distribution = scheduler.distribute(known, printers, needsByJob)
        return mapOf(
            "ok" to true,
            "assignments" to distribution.assignments.map {
                mapOf(
                    "jobId" to it.jobId,
                    "printerId" to it.printerId,
                    "printerName" to names[it.printerId],
                    "finishInMs" to it.finishInMs
                )
            },
            "unassigned" to distribution.unassigned,
            "needsNotRecorded" to missing
        )
    }
}
