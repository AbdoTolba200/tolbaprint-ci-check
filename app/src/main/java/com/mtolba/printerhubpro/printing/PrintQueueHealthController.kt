package com.mtolba.printerhubpro.printing

/**
 * Spec 33.5/33.6, the one place a queue snapshot becomes a health report and an audit trail.
 *
 * The queue stays a pure state holder and [PrintQueueHealth] owns the rules; this class is the
 * seam a caller uses so the wiring is one call instead of four. No I/O, no threads, no state kept
 * between calls: pass the snapshots in, take the report out, and write it wherever the app already
 * keeps such things.
 *
 * It exists to stop the report from claiming more than was measured, and each [Report] field that is
 * not a plain answer is there for that reason:
 * - A running job with a start time and no progress record is measured from its start, because that
 *   is the only fact there is. Those ids come back in [Report.measuredFromStart], so a caller can say
 *   "no progress recorded since it started at X" instead of implying a report was expected and late.
 * - A running job with neither a start time nor a progress record cannot be measured at all. health()
 *   has no way to say that and returns HEALTHY, so those ids come back in [Report.unmeasured].
 * - A job whose retry count was never recorded is counted as zero attempts by health(), which is the
 *   claim "never retried". Those ids come back in [Report.attemptsUnknown] so the caller does not
 *   pass that claim on.
 */
class PrintQueueHealthController(
    private val clock: () -> Long = System::currentTimeMillis,
    /** 33.6: when set, every observation's audit entries are appended here. null keeps the old behaviour. */
    private val auditStore: QueueAuditStore? = null
) {
    /**
     * @param atMs the clock reading the report was taken at, so a caller can say when it was taken
     * @param health one row per job in the snapshot passed as `next`
     * @param audit what changed between the previous snapshot and the next one
     * @param measuredFromStart running jobs whose silence is measured from their start time
     * @param unmeasured running jobs with no time at all to measure from
     * @param attemptsUnknown jobs with no recorded retry count, which health() counts as zero
     * @param probeUnreachable the printers the caller's probe could not reach, echoed back as given
     * @param pollUnreachable the printers whose poll kept failing, echoed back as given
     */
    data class Report(
        val atMs: Long,
        val health: List<PrintQueueHealth.HealthReport>,
        val audit: List<PrintQueueHealth.AuditEntry>,
        val measuredFromStart: Set<String>,
        val unmeasured: Set<String>,
        val attemptsUnknown: Set<String>,
        val probeUnreachable: Set<String>,
        val pollUnreachable: Set<String>,
        /** 33.6: true when the entries were stored, false when the store refused them, null when no store is set. */
        val auditPersisted: Boolean? = null
    )

    /**
     * @param previous the snapshot the caller last reported on; empty on the first pass
     * @param next the snapshot now
     * @param noProgressAfterMs how long a silence has to be before it is worth reporting. The caller
     *        chooses it, because how long is too long is a judgement about what the user should be
     *        told, and neither the queue nor the scheduler has grounds for it.
     * @param probeUnreachable printers a direct probe could not reach
     * @param pollUnreachable printers whose status poll failed repeatedly
     *
     * The two unreachable sets are kept apart on the way in and on the way out. [PrintQueueHealth]
     * reports one LOST_CONNECTION for either cause, so the distinction is lost in the health rows;
     * they are echoed in the [Report] so the difference is still available to whoever shows it.
     */
    fun observe(
        previous: List<QueuedJob>,
        next: List<QueuedJob>,
        noProgressAfterMs: Long,
        probeUnreachable: Set<String> = emptySet(),
        pollUnreachable: Set<String> = emptySet()
    ): Report {
        val now = clock()
        val running = next.filter { it.state == QueuedJobState.RUNNING }
        val fromStart = running.filter { it.lastProgressAtMs == null && it.startedAtMs != null }
            .mapTo(mutableSetOf()) { it.id }
        val unmeasured = running.filter { it.lastProgressAtMs == null && it.startedAtMs == null }
            .mapTo(mutableSetOf()) { it.id }
        // A job with no progress record is measured from its start, and a job with neither time is
        // left out of the map entirely rather than given a made-up one.
        val progressSince = running.mapNotNull { job ->
            val at = job.lastProgressAtMs ?: job.startedAtMs
            if (at == null) null else job.id to at
        }.toMap()
        // Same rule for retries: an absent count is left out rather than sent as zero.
        val attempts = next.mapNotNull { job -> job.attempts?.let { job.id to it } }.toMap()
        val attemptsUnknown = next.filter { it.attempts == null }.mapTo(mutableSetOf()) { it.id }
        val auditEntries = PrintQueueHealth.audit(previous, next, now)
        val persisted = auditStore?.append(auditEntries)
        return Report(
            atMs = now,
            health = PrintQueueHealth.health(
                jobs = next,
                lastProgressAtMs = progressSince,
                attempts = attempts,
                unreachablePrinters = probeUnreachable + pollUnreachable,
                nowMs = now,
                noProgressAfterMs = noProgressAfterMs
            ),
            audit = auditEntries,
            measuredFromStart = fromStart,
            unmeasured = unmeasured,
            attemptsUnknown = attemptsUnknown,
            probeUnreachable = probeUnreachable,
            pollUnreachable = pollUnreachable,
            auditPersisted = persisted
        )
    }
}
