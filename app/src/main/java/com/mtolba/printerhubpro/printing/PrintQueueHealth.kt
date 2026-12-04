package com.mtolba.printerhubpro.printing

/**
 * Spec 33.5/33.6: what the queue can say about jobs that need attention, and what changed between two
 * snapshots.
 *
 * This lives outside [PrintQueueScheduler] on purpose. The scheduler also ranks and distributes, and
 * that needs the decision engine, the printer model and Room; anything sharing its file cannot be
 * compiled or tested without all of it. Nothing here needs more than a snapshot, so it can be tested
 * against the real code instead of a copy of it.
 */
object PrintQueueHealth {
    // ---- 33.5 jobs that need saying something about -------------------------------------------

    /**
     * NO_PROGRESS_RECORDED is named for the observation, not for a verdict. LOST_CONNECTION and
     * RETRY_LOOP are conclusions drawn from facts the app holds - the printer is unreachable, the
     * attempts have repeated - so they are allowed to be conclusions. A long silence is not: the
     * only fact is that no progress record exists for that long, and a job can be printing perfectly
     * while reporting nothing. The name says what was seen, so a caller cannot show the user a
     * verdict the data does not support.
     */
    enum class Health { HEALTHY, NO_PROGRESS_RECORDED, RETRY_LOOP, LOST_CONNECTION }

    data class HealthReport(val jobId: String, val health: Health, val detail: String)

    /**
     * 33.5: a job that is running with no progress record for a while, that keeps failing, or that
     * lost its printer. The point is to show an explicit state instead of a progress bar that never
     * changes. [noProgressAfterMs] is the caller's threshold; how long a silence has to be before it
     * is worth showing is not this function's decision.
     *
     * A job with no entry in [lastProgressAtMs] is not measured at all and comes back HEALTHY, which
     * means "nothing was measured", not "all is well". A caller that can tell the difference must.
     */
    fun health(
        jobs: List<QueuedJob>,
        lastProgressAtMs: Map<String, Long>,
        attempts: Map<String, Int>,
        unreachablePrinters: Set<String>,
        nowMs: Long,
        noProgressAfterMs: Long = 5 * 60 * 1000L,
        maxAttempts: Int = 3
    ): List<HealthReport> = jobs.map { job ->
        val last = lastProgressAtMs[job.id]
        val tries = attempts[job.id] ?: 0
        val report = when {
            job.state == QueuedJobState.RUNNING && job.printerId in unreachablePrinters ->
                HealthReport(job.id, Health.LOST_CONNECTION, "انقطع الاتصال بالطابعة أثناء التنفيذ.")
            tries > maxAttempts ->
                HealthReport(job.id, Health.RETRY_LOOP, "أُعيدت المحاولة $tries مرة؛ يبدو أنها تفشل في كل مرة.")
            job.state == QueuedJobState.RUNNING && last != null && nowMs - last > noProgressAfterMs ->
                HealthReport(
                    job.id,
                    Health.NO_PROGRESS_RECORDED,
                    "لا يوجد سجل تقدم منذ ${(nowMs - last) / 1000} ثانية."
                )
            else -> HealthReport(job.id, Health.HEALTHY, "")
        }
        report
    }

    // ---- 33.6 audit ------------------------------------------------------------------------

    data class AuditEntry(val atMs: Long, val jobId: String, val kind: String, val detail: String)

    /**
     * 33.6: an automatic decision (an assignment, a move, a hold) as one record, with the reason codes
     * it was made for. The caller passes the codes from the plan or the distribution it acted on.
     */
    fun automaticDecision(atMs: Long, jobId: String, what: String, reasonCodes: List<String>): AuditEntry =
        AuditEntry(atMs, jobId, "AUTOMATIC_DECISION", "$what | reasons=${reasonCodes.joinToString(",")}")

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
}
