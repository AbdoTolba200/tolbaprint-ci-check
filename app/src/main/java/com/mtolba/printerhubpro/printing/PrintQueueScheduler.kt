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
) : QueueScheduler {

    /**
     * 33.3 / 35.3: the next job for this printer.
     *
     * Priority bands are respected first: a low priority job never overtakes a high priority one that
     * is due. Inside the highest band present, the shortest expected job goes first, which is what
     * actually shortens the queue for everyone behind it. A job with no estimate is not assumed to be
     * fast or slow: it goes after the jobs that do have one, in the queue's own order.
     */
    override fun nextJobId(printerId: String, waiting: List<QueuedJob>, nowMs: Long): String? {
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

    // ---- 34.13 admission: a stopped printer's queue refuses new sends ----------------------

    /**
     * 34.13: whether a NEW send may enter this printer's queue. [frozenReason] is the freeze reason the caller read
     * from the queue (or the send-freeze registry), null when the printer is not frozen. A frozen printer answers
     * with a reason, so the user hears "stopped, here is why" now, not after a job has sat in a queue whose takeNext
     * skips that printer and so can never drain. Pure: it decides, the caller refuses. Nothing already queued or
     * already sent is touched here, because what the printer received may still print.
     */
    fun admitSend(printerId: String, frozenReason: String?): Reason? =
        if (frozenReason.isNullOrBlank()) {
            null
        } else {
            Reason(
                SEND_FROZEN_CODE,
                "الطابعة $printerId متوقفة عن الإرسال ($frozenReason). لم تُرسل المهمة ولم تدخل الطابور. " +
                    "المهام التي أُرسلت من قبل لم تُعدّ فاشلة وقد تُطبع.",
                "queue"
            )
        }

    companion object {
        /** The code BridgeErrors already reads in a message, so the screen shows its frozen-printer text. */
        const val SEND_FROZEN_CODE = "PRINTER_SENDS_FROZEN"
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

/**
 * 34.13: the send was refused before it entered the queue because the printer is stopped. The message starts with
 * the code so [com.mtolba.printerhubpro.flutter.BridgeErrors] maps it to the same code the wire-level refusal uses.
 */
class PrinterSendsFrozenRefused(val printerId: String, val reason: Reason) :
    IllegalStateException("${reason.code}: ${reason.textAr}")
