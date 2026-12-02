package com.mtolba.printerhubpro.printing

/**
 * Spec §33: the queue's scheduling brain, plus the estimates and the audit that go with it.
 *
 * [nextJobId] is the seam [PrintJobQueue] calls under its own lock, so it holds no lock, does no I/O
 * and never calls back into the queue: it only reads the list it is handed. The queue has already
 * filtered to this printer's jobs that are queued and due now, so this function can never start a
 * job that is not due, another printer's job, or a second job on a busy printer.
 *
 * The rest is pure: wait estimates that are labelled as estimates, health states that say "stuck"
 * instead of leaving a spinner up forever, an audit of every change, and a distribution of
 * independent jobs across printers that never splits one job.
 */
class PrintQueueScheduler(
    /** How long each job is expected to take, by job id. A missing entry is unknown, not zero. */
    private val estimatedDurationMs: Map<String, Long> = emptyMap(),
    /** When false, the shortest job wins regardless of priority. Default keeps the user's priority. */
    private val respectPriority: Boolean = true
) {

    /**
     * 33.3 / 35.3: the next job for this printer.
     *
     * Priority bands are respected first: a low priority job never overtakes a high priority one that
     * is due. Inside the highest band present, the shortest expected job goes first, which is what
     * actually shortens the queue for everyone behind it. A job with no estimate is not assumed to be
     * fast or slow: it goes after the jobs that do have one, in the queue's own order.
     */
    fun nextJobId(printerId: String, waiting: List<QueuedJob>, nowMs: Long): String? {
        val due = waiting.filter {
            it.printerId == printerId && it.state == QueuedJobState.QUEUED && it.notBeforeMs <= nowMs
        }
        if (due.isEmpty()) return null
        val band = due.maxOf { it.priority.rank }
        val candidates = if (respectPriority) due.filter { it.priority.rank == band } else due
        return candidates.minWithOrNull(
            compareBy<QueuedJob> { estimatedDurationMs[it.id] ?: Long.MAX_VALUE }
                .thenBy { it.notBeforeMs }
                .thenBy { it.enqueuedSeq }
        )?.id
    }

    // ---- 33.2 wait estimates ---------------------------------------------------------------

    data class WaitEstimate(
        val jobId: String,
        /** Estimated wait before it starts. Null when the job ahead has no estimate. */
        val startsInMs: Long?,
        val finishesInMs: Long?,
        val confidence: FactConfidence
    )

    /**
     * 33.2: when each waiting job is expected to start and finish, marked ESTIMATED. If the job in
     * front has no known duration the queue behind it is unknown, not "soon".
     */
    fun estimateWaits(
        printerId: String,
        running: QueuedJob?,
        waiting: List<QueuedJob>,
        nowMs: Long
    ): List<WaitEstimate> {
        val ordered = waiting
            .filter { it.printerId == printerId && it.state == QueuedJobState.QUEUED }
            .sortedWith(
                compareByDescending<QueuedJob> { it.priority.rank }
                    .thenBy { it.notBeforeMs }
                    .thenBy { it.enqueuedSeq }
            )
        var cursor: Long? = when {
            running == null -> 0L
            else -> estimatedDurationMs[running.id]
        }
        val startFrom = ordered.firstOrNull()?.notBeforeMs?.let { it - nowMs } ?: 0L
        cursor = cursor?.let { maxOf(it, startFrom.coerceAtLeast(0L)) }
        return ordered.map { job ->
            val duration = estimatedDurationMs[job.id]
            val starts = cursor
            val finishes = if (starts != null && duration != null) starts + duration else null
            if (starts != null && duration != null) cursor = finishes else cursor = null
            WaitEstimate(
                jobId = job.id,
                startsInMs = starts,
                finishesInMs = finishes,
                confidence = if (finishes != null) FactConfidence.ESTIMATED else FactConfidence.UNKNOWN
            )
        }
    }

    // ---- 33.5 stuck jobs -------------------------------------------------------------------

    enum class Health { HEALTHY, STUCK, RETRY_LOOP, LOST_CONNECTION }

    data class HealthReport(val jobId: String, val health: Health, val detail: String)

    /**
     * 33.5: a job that is running but has not moved, keeps failing, or lost its printer. The point is
     * to show an explicit state instead of a progress bar that never changes.
     */
    fun health(
        jobs: List<QueuedJob>,
        lastProgressAtMs: Map<String, Long>,
        attempts: Map<String, Int>,
        unreachablePrinters: Set<String>,
        nowMs: Long,
        stuckAfterMs: Long = 5 * 60 * 1000L,
        maxAttempts: Int = 3
    ): List<HealthReport> = jobs.map { job ->
        val last = lastProgressAtMs[job.id]
        val tries = attempts[job.id] ?: 0
        val report = when {
            job.state == QueuedJobState.RUNNING && job.printerId in unreachablePrinters ->
                HealthReport(job.id, Health.LOST_CONNECTION, "انقطع الاتصال بالطابعة أثناء التنفيذ.")
            tries > maxAttempts ->
                HealthReport(job.id, Health.RETRY_LOOP, "أُعيدت المحاولة $tries مرة؛ يبدو أنها تفشل في كل مرة.")
            job.state == QueuedJobState.RUNNING && last != null && nowMs - last > stuckAfterMs ->
                HealthReport(
                    job.id,
                    Health.STUCK,
                    "لا تقدم منذ ${(nowMs - last) / 1000} ثانية."
                )
            else -> HealthReport(job.id, Health.HEALTHY, "")
        }
        report
    }

    // ---- 33.6 audit ------------------------------------------------------------------------

    data class AuditEntry(val atMs: Long, val jobId: String, val kind: String, val detail: String)

    /**
     * 33.6: every change of state, printer or priority, and every removal, as one record. Comparing
     * two snapshots is enough: the queue itself stays a pure state holder.
     */
    fun audit(previous: List<QueuedJob>, next: List<QueuedJob>, atMs: Long): List<AuditEntry> {
        val before = previous.associateBy { it.id }
        val after = next.associateBy { it.id }
        val entries = mutableListOf<AuditEntry>()
        after.forEach { (id, job) ->
            val old = before[id]
            if (old == null) {
                entries += AuditEntry(atMs, id, "ENQUEUED", "printer=${job.printerId} priority=${job.priority} due=${job.notBeforeMs}")
                return@forEach
            }
            if (old.state != job.state) {
                entries += AuditEntry(atMs, id, "STATE", "${old.state}->${job.state}")
            }
            if (old.printerId != job.printerId) {
                entries += AuditEntry(atMs, id, "PRINTER", "${old.printerId}->${job.printerId}")
            }
            if (old.priority != job.priority) {
                entries += AuditEntry(atMs, id, "PRIORITY", "${old.priority}->${job.priority}")
            }
            if (old.notBeforeMs != job.notBeforeMs) {
                entries += AuditEntry(atMs, id, "SCHEDULE", "${old.notBeforeMs}->${job.notBeforeMs}")
            }
        }
        before.keys.filter { it !in after.keys }.forEach { gone ->
            entries += AuditEntry(atMs, gone, "REMOVED", "لم يعد في الطابور.")
        }
        return entries
    }

    // ---- 33.3 operations the path cannot honour --------------------------------------------

    enum class Operation { PRIORITY, SCHEDULE, PAUSE, CANCEL }

    /**
     * 33.3: an operation is offered only when the path executing the job can actually perform it.
     * The caller declares what its path supports; anything else is refused with a reason instead of
     * a button that does nothing.
     */
    fun canPerform(operation: Operation, supportedByPath: Set<Operation>): Reason? =
        if (operation in supportedByPath) {
            null
        } else {
            Reason(
                "OPERATION_UNSUPPORTED_$operation",
                "مسار التنفيذ الحالي لا يدعم $operation؛ لن أعرضه كأنه متاح.",
                null
            )
        }

    // ---- 33.4 distribution -----------------------------------------------------------------

    data class Assignment(val jobId: String, val printerId: String, val finishInMs: Long?)

    data class Distribution(
        val assignments: List<Assignment>,
        val unassigned: List<String>,
        val reasons: List<Reason>
    )

    /**
     * 33.4: independent jobs go to the printer that can finish them soonest, by hard constraints
     * first and estimated load second. One job is never split across printers here: a job that needs
     * to continue somewhere else goes through [PrintRecoveryPlanner], which is the only path allowed
     * to send part of a job.
     */
    fun distribute(
        waiting: List<QueuedJob>,
        printers: List<PrinterSnapshot>,
        needsByJob: Map<String, JobNeeds>,
        policy: DecisionPolicy = DecisionPolicy()
    ): Distribution {
        val loadMs = printers.associate { it.printerId to 0L }.toMutableMap()
        val assignments = mutableListOf<Assignment>()
        val unassigned = mutableListOf<String>()
        val reasons = mutableListOf<Reason>()

        val ordered = waiting
            .filter { it.state == QueuedJobState.QUEUED }
            .sortedWith(
                compareByDescending<QueuedJob> { it.priority.rank }
                    .thenBy { it.notBeforeMs }
                    .thenBy { it.enqueuedSeq }
            )

        ordered.forEach { job ->
            val needs = needsByJob[job.id] ?: JobNeeds()
            val eligibleIds = PrintDecisionEngine.decide(needs, printers, policy).eligible.map { it.printerId }.toSet()
            val candidates = printers.filter { it.printerId in eligibleIds }
            if (candidates.isEmpty()) {
                unassigned += job.id
                reasons += Reason(
                    "NO_PRINTER_FOR_${job.id}",
                    "لا طابعة تحقق شروط المهمة ${job.id}.",
                    null
                )
                return@forEach
            }
            val duration = estimatedDurationMs[job.id]
            val target = candidates.minByOrNull { printer ->
                val busy = (printer.queuedJobs ?: 0).toLong() * 60_000L
                (loadMs[printer.printerId] ?: 0L) + busy
            } ?: candidates.first()
            val finish = duration?.let { (loadMs[target.printerId] ?: 0L) + it }
            if (duration != null) {
                loadMs[target.printerId] = finish ?: 0L
            }
            assignments += Assignment(job.id, target.printerId, finish)
        }

        return Distribution(assignments, unassigned, reasons)
    }
}
