package com.mtolba.printerhubpro.printing

enum class QueuedJobState { QUEUED, RUNNING, PAUSED, CANCELED, DONE, FAILED }

enum class JobPriority(val rank: Int) { LOW(0), NORMAL(1), HIGH(2) }

data class QueuedJob(
    val id: String,
    val printerId: String,
    val priority: JobPriority,
    /** Earliest time the job may start (scheduled print). 0 = now. */
    val notBeforeMs: Long,
    val enqueuedSeq: Long,
    val state: QueuedJobState,
    /**
     * When the queue accepted this job, or null when nothing recorded it. Null is "not recorded",
     * never midnight 1970: a caller that shows a creation time must show the absence rather than
     * substitute zero, which reads as a real time the user can act on.
     */
    val enqueuedAtMs: Long? = null,
    /** When [PrintJobQueue.takeNext] started this job. Null while it is still waiting. */
    val startedAtMs: Long? = null,
    /**
     * When the executor last reported progress for this job, or null when no progress has ever been
     * reported for it. Null means exactly that: no record. It is not zero, it is not "just started",
     * and it is not "stuck". An old heartbeat is absence of news, not proof of a stall, so the queue
     * never concludes that a job is stuck; it returns the fact and the caller decides what to say.
     * A caller with a start time and no progress record says "no progress recorded since it started
     * at <startedAtMs>"; a caller with neither says the time is unknown. When such a gap is worth
     * showing is the caller's threshold to choose, not the queue's.
     */
    val lastProgressAtMs: Long? = null,
    /**
     * How many times the queue has put this job back for another try. The queue creates every entry
     * it holds, so 0 here is a recorded fact: accepted, never retried. Null is the other thing - no
     * record at all - and it must not be read as 0, because "never retried" is a claim and a missing
     * count cannot support it. A retry loop cannot be ruled out from an absence.
     */
    val attempts: Int? = null
)


/**
 * Spec 33.3/33.4 scheduler seam. An optional scheduler picks which already-waiting job starts
 * next for a printer, so fleet balancing, time windows and constraint solving live outside the
 * queue. It can only choose among the jobs the queue has already found due for that printer;
 * anything else it returns is ignored and the queue falls back to its own ordering.
 *
 * It is called while the queue holds its lock, so an implementation must not call back into
 * this queue (that would deadlock) and must be fast. A scheduler that throws is treated like one
 * that returned null: the queue starts its own next job.
 */
fun interface QueueScheduler {
    /** @return the id of a job in [waiting], or null to let the queue decide. */
    fun nextJobId(printerId: String, waiting: List<QueuedJob>, nowMs: Long): String?
}

/**
 * Spec 29/33 queue core. Pure state, no threads, no I/O, no sending. A caller asks
 * [takeNext] and gets at most one job per printer at a time (printers are serial devices).
 * Ordering: higher priority first, then earlier notBefore, then enqueue order.
 * Paused printers and paused jobs are skipped; nothing is started before its notBefore.
 */
class PrintJobQueue(
    private val clock: () -> Long = System::currentTimeMillis,
    private val scheduler: QueueScheduler? = null
) {
    private val lock = Any()

    /**
     * How many scheduler calls threw and were ignored. The queue is pure state with no logging, so
     * this is what a caller reports: without it a scheduler that threw looks exactly like one that
     * declined to pick, which is the fault that hides itself.
     */
    var schedulerFailureCount: Long = 0L
        private set

    /** Message of the last scheduler failure, for the caller's log line. Null until one happens. */
    var lastSchedulerFailure: String? = null
        private set
    private val jobs = LinkedHashMap<String, QueuedJob>()
    /** 34.13: printers that stopped working, with the reason the caller gave. A frozen printer gets no new units. */
    private val frozenPrinters = LinkedHashMap<String, String>()
    /** When a freeze lapses on its own. A printer absent from this map is frozen until someone lifts it. */
    private val frozenUntilMs = HashMap<String, Long>()

    /**
     * The user's own hold on a waiting job, with the reason they gave. A hold exists only because the
     * user asked for one: no path in the queue infers it, and a job is never held by default. The
     * reason travels with the row, so a held job is never a job that looks stuck for no reason.
     */
    private val jobHoldReasons = LinkedHashMap<String, String>()
    private var seq = 0L

    /** Returns false when [id] already exists (idempotent enqueue). */
    fun enqueue(id: String, printerId: String, priority: JobPriority = JobPriority.NORMAL, notBeforeMs: Long = 0L): Boolean =
        synchronized(lock) {
            if (id.isBlank() || printerId.isBlank() || jobs.containsKey(id)) return false
            val now = clock()
            jobs[id] = QueuedJob(
                id, printerId, priority, notBeforeMs, ++seq, QueuedJobState.QUEUED,
                enqueuedAtMs = now, attempts = 0
            )
            true
        }

    /** Next runnable job for [printerId], marked RUNNING; null if busy, frozen, or nothing due. */
    fun takeNext(printerId: String): QueuedJob? = synchronized(lock) {
        pruneExpiredFreezes()
        if (printerId in frozenPrinters) return null
        if (jobs.values.any { it.printerId == printerId && it.state == QueuedJobState.RUNNING }) return null
        val now = clock()
        val waiting = jobs.values
            .filter { it.printerId == printerId && it.state == QueuedJobState.QUEUED && it.notBeforeMs <= now }
            .sortedWith(compareByDescending<QueuedJob> { it.priority.rank }.thenBy { it.notBeforeMs }.thenBy { it.enqueuedSeq })
        if (waiting.isEmpty()) return null
        // Spec 33.4: the scheduler may reorder, never invent. A pick outside the waiting set
        // (a job that is not due, belongs to another printer, or no longer exists) is ignored.
        // A scheduler is external code on the print path. If it throws, the queue starts its own
        // next job rather than passing the failure to whoever called takeNext.
        val pick = try {
            scheduler?.nextJobId(printerId, waiting, now)
        } catch (e: Exception) {
            schedulerFailureCount++
            lastSchedulerFailure = e.message ?: e::class.java.simpleName
            null
        }
        val scheduled = pick?.let { id -> waiting.firstOrNull { it.id == id } }
        val next = scheduled ?: waiting.first()
        val running = next.copy(state = QueuedJobState.RUNNING, startedAtMs = now)
        jobs[next.id] = running
        running
    }

    /**
     * Records that the executor saw progress for a running job at [atMs]. Returns false when the job
     * is not running: a waiting or finished job must not gain a progress record, because a job that
     * is silent plus a fresh heartbeat is exactly the lie this exists to prevent. A time older than
     * the one already stored does not move the record backwards.
     */
    fun noteProgress(id: String, atMs: Long = clock()): Boolean = synchronized(lock) {
        val j = jobs[id] ?: return false
        if (j.state != QueuedJobState.RUNNING) return false
        val stored = j.lastProgressAtMs
        if (stored == null || atMs > stored) jobs[id] = j.copy(lastProgressAtMs = atMs)
        true
    }

    /**
     * Running jobs with their recorded times, for a caller that wants to show or judge them. This is
     * the fact only: nothing here ages a job out, marks it stuck, or guesses when it will finish.
     *
     * It returns the queue's own entries rather than a separate progress type on purpose. The journal
     * already declares a JobProgress, and that one is copy and page watermarks; a second type with the
     * same name and a different shape is how a job's progress ends up written in one vocabulary and
     * read back in another. A caller that wants only the times reads the three fields it needs.
     */
    fun runningProgress(printerId: String? = null): List<QueuedJob> = synchronized(lock) {
        jobs.values.filter {
            it.state == QueuedJobState.RUNNING && (printerId == null || it.printerId == printerId)
        }
    }

    fun complete(id: String): Boolean = finish(id, QueuedJobState.DONE)
    fun fail(id: String): Boolean = finish(id, QueuedJobState.FAILED)

    /**
     * Closes an entry the sender has finished with, whether or not anything ever started it.
     *
     * [complete] and [fail] move a RUNNING entry only, which is right for a send that was on the wire
     * and wrong for the entry the send path creates at the waiting point. When a submission throws or
     * is cancelled before [takeNext] reaches its entry, that entry is still QUEUED, so both of them
     * return false and leave it there. Nothing purges a QUEUED entry, so it would sit in the queue for
     * the life of the process, count in [waitingCount] for ever, and be started by the next
     * [takeNext] for that printer - and from then on the entry is RUNNING with no sender, which makes
     * every later takeNext for that printer return null.
     *
     * [to] must be DONE or FAILED: those are the two states that mean the entry is over. A queued job
     * that will never be sent is FAILED rather than CANCELED because that is the vocabulary the rest
     * of the app reads; CANCELED means a person cancelled it through [cancel]. Returns false when the
     * entry is already finished, so closing twice cannot reopen anything.
     */
    fun close(id: String, to: QueuedJobState): Boolean = synchronized(lock) {
        require(to == QueuedJobState.DONE || to == QueuedJobState.FAILED) {
            "close() ends an entry as DONE or FAILED, not $to"
        }
        val j = jobs[id] ?: return false
        if (j.state != QueuedJobState.QUEUED && j.state != QueuedJobState.RUNNING) return false
        jobs[id] = j.copy(state = to)
        true
    }

    /**
     * Puts a failed job back in the queue for another try, and counts the retry. Returns false when
     * the job is not FAILED: a running job is already on the wire and retrying it would send it
     * twice, and a done one must never be sent again. The new attempt starts clean - no start time,
     * no progress record - and goes to the back of its printer's line, because a job that has already
     * had its turn must not overtake the jobs that have not.
     */
    fun retry(id: String): Boolean = synchronized(lock) {
        val j = jobs[id] ?: return false
        if (j.state != QueuedJobState.FAILED) return false
        // A retried job is waiting again, so a hold recorded before the failure no longer applies.
        jobHoldReasons.remove(id)
        jobs[id] = j.copy(
            state = QueuedJobState.QUEUED,
            attempts = (j.attempts ?: 0) + 1,
            startedAtMs = null,
            lastProgressAtMs = null,
            enqueuedSeq = ++seq
        )
        true
    }

    /** Cancels a waiting or paused job. A RUNNING job cannot be canceled here: it is already on the wire. */
    fun cancel(id: String): Boolean = synchronized(lock) {
        val j = jobs[id] ?: return false
        if (j.state != QueuedJobState.QUEUED && j.state != QueuedJobState.PAUSED) return false
        jobs[id] = j.copy(state = QueuedJobState.CANCELED)
        // A cancelled job is not held any more: a reason for a job that no longer exists would outlive it.
        jobHoldReasons.remove(id)
        true
    }

    /**
     * Holds one waiting job until the user releases it.
     *
     * Only an explicit user action may call this - nothing in the queue holds a job on its own - and a
     * blank reason is refused, so a held job always has something to say about why it is not moving.
     * Returns false for a job that is not waiting: a running job is already on the wire.
     */
    fun holdJob(id: String, reason: String): Boolean = synchronized(lock) {
        if (reason.isBlank()) return false
        val j = jobs[id] ?: return false
        if (j.state != QueuedJobState.QUEUED) return false
        jobs[id] = j.copy(state = QueuedJobState.PAUSED)
        jobHoldReasons[id] = reason
        true
    }

    /**
     * Releases a job the user held. False when it was not held by the user, so a release is never a
     * silent success and a printer pause is never lifted by a job control.
     */
    fun releaseJob(id: String): Boolean = synchronized(lock) {
        val j = jobs[id] ?: return false
        if (j.state != QueuedJobState.PAUSED || !jobHoldReasons.containsKey(id)) return false
        jobs[id] = j.copy(state = QueuedJobState.QUEUED)
        jobHoldReasons.remove(id)
        true
    }

    /**
     * True when [id] is paused for any reason - a person's hold or an arrival hold.
     *
     * The reason-less question, for the turn-taking: it does not care who held the job, only that it is held.
     * [isJobHeldFor] stays the one a release asks, because a release must never lift someone else's hold.
     */
    fun isJobHeld(id: String): Boolean = synchronized(lock) {
        jobs[id]?.state == QueuedJobState.PAUSED
    }

    /**
     * Puts a job back in the waiting line, undoing a [takeNext] that must not start it.
     *
     * Used by the lane when it takes the next job and finds it held: the turn must not be spent on a job the
     * person paused, and the entry must go back to QUEUED rather than staying RUNNING, because a RUNNING entry
     * would block every job behind it on that printer. Its position in line is kept - enqueuedSeq does not
     * change - so it takes the turn it would have taken, once the hold is released.
     */
    fun returnToQueue(id: String): Boolean = synchronized(lock) {
        val j = jobs[id] ?: return false
        if (j.state != QueuedJobState.RUNNING) return false
        jobs[id] = j.copy(state = QueuedJobState.QUEUED, startedAtMs = null)
        true
    }

    /**
     * True only when [id] is paused with exactly [reason] as its recorded hold. A job some other control
     * held, with another reason, is not held for the caller, so the caller never releases it.
     */
    fun isJobHeldFor(id: String, reason: String): Boolean = synchronized(lock) {
        val j = jobs[id] ?: return false
        j.state == QueuedJobState.PAUSED && jobHoldReasons[id] == reason
    }

    /** Releases [id] only when [isJobHeldFor] says the hold is the caller's own. */
    fun releaseJobHeldFor(id: String, reason: String): Boolean = synchronized(lock) {
        if (!isJobHeldFor(id, reason)) return false
        releaseJob(id)
    }

    /**
     * Changes the line a job shows for its own hold, still held. False unless [id] is held for [expected],
     * so a line is never written over a hold someone else placed.
     */
    fun replaceHoldReason(id: String, expected: String, newReason: String): Boolean = synchronized(lock) {
        if (newReason.isBlank() || !isJobHeldFor(id, expected)) return false
        jobHoldReasons[id] = newReason
        true
    }

    /** Why the user held [id], or null when no hold is recorded for it. */
    fun jobHoldReason(id: String): String? = synchronized(lock) { jobHoldReasons[id] }

    /** Every recorded hold, for the queue rows. A copy: the caller reads it outside the lock. */
    fun jobHoldReasons(): Map<String, String> = synchronized(lock) { jobHoldReasons.toMap() }

    /**
     * 34.13: a fault was detected on [printerId], so no new unit goes to it. This is not a pause the
     * user chose and it is not a verdict on what was already sent: a RUNNING job keeps its state and
     * nothing is failed, canceled or requeued here, because what the printer already received may
     * still print. Returns false for a blank id or reason. Freezing twice keeps the first reason.
     */
    fun freezePrinter(printerId: String, reason: String, ttlMs: Long? = null): Boolean = synchronized(lock) {
        if (printerId.isBlank() || reason.isBlank()) return false
        pruneExpiredFreezes()
        if (printerId !in frozenPrinters) {
            frozenPrinters[printerId] = reason
            // 34.13: a freeze the caller can only lift by seeing the fault clear must also lapse on its own, or a
            // probe that stops running leaves the printer stopped with nobody to explain it. null keeps the old
            // meaning (no expiry) for a caller that really wants one.
            if (ttlMs != null) frozenUntilMs[printerId] = clock() + ttlMs.coerceAtLeast(1L) else frozenUntilMs.remove(printerId)
        }
        true
    }

    /** Lifts a freeze. Returns false when the printer was not frozen. Only the caller that saw the fault clear should call it. */
    fun unfreezePrinter(printerId: String): Boolean = synchronized(lock) {
        pruneExpiredFreezes()
        frozenUntilMs.remove(printerId)
        frozenPrinters.remove(printerId) != null
    }

    fun isPrinterFrozen(printerId: String) = synchronized(lock) { pruneExpiredFreezes(); printerId in frozenPrinters }

    /** Why [printerId] is frozen, or null when it is not. */
    fun freezeReason(printerId: String): String? = synchronized(lock) { pruneExpiredFreezes(); frozenPrinters[printerId] }

    /** Drops every freeze whose time has passed. Called under [lock] before any read of the freeze maps. */
    private fun pruneExpiredFreezes() {
        if (frozenUntilMs.isEmpty()) return
        val now = clock()
        val expired = frozenUntilMs.filterValues { now >= it }.keys.toList()
        expired.forEach { frozenUntilMs.remove(it); frozenPrinters.remove(it) }
    }

    fun get(id: String): QueuedJob? = synchronized(lock) { jobs[id] }
    fun snapshot(printerId: String? = null): List<QueuedJob> = synchronized(lock) {
        jobs.values.filter { printerId == null || it.printerId == printerId }
    }

    /**
     * How many jobs are waiting for [printerId] right now: entries in QUEUED and nothing else.
     *
     * A job that has taken its turn is RUNNING, which is not waiting, and a finished entry is not
     * waiting either. This is the question the lane's callers ask - "is anything queued behind this
     * printer" - and it is answered here because the queue is what holds the entries, not the
     * fairness lock that used to keep its own list.
     */
    fun waitingCount(printerId: String): Int = synchronized(lock) {
        jobs.values.count { it.printerId == printerId && it.state == QueuedJobState.QUEUED }
    }

    /** Drops finished entries (DONE, FAILED, CANCELED) to bound memory. */
    fun purgeFinished(): Int = synchronized(lock) {
        val gone = jobs.values.filter {
            it.state == QueuedJobState.DONE || it.state == QueuedJobState.FAILED || it.state == QueuedJobState.CANCELED
        }.map { it.id }
        gone.forEach { jobs.remove(it) }
        gone.size
    }

    private fun finish(id: String, to: QueuedJobState): Boolean = move(id, QueuedJobState.RUNNING, to)

    private fun move(id: String, from: QueuedJobState, to: QueuedJobState): Boolean = synchronized(lock) {
        val j = jobs[id] ?: return false
        if (j.state != from) return false
        jobs[id] = j.copy(state = to)
        // The reason belongs to the held state only: any move out of it forgets the reason with it.
        if (to != QueuedJobState.PAUSED) jobHoldReasons.remove(id)
        true
    }
}
