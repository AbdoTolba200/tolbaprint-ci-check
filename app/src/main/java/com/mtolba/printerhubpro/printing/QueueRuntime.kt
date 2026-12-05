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
        nowMs: Long,
        holds: Map<String, PrinterHold> = emptyMap()
    ): Map<String, Any?> = mapOf(
        "ok" to true,
        // holdKind/holdReason say why a queued job is not starting (34.13): the printer is frozen or paused.
        // Null means no hold is recorded, never "no reason".
        "rows" to QueueRowsBridge.toMaps(rows(jobs, printerNames, percents, nowMs)).map { row ->
            val hold = holds[row["printerId"]]
            row + mapOf("holdKind" to hold?.kind, "holdReason" to hold?.reason)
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
