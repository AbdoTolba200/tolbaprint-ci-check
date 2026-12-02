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
    val state: QueuedJobState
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
    private val pausedPrinters = mutableSetOf<String>()
    private var seq = 0L

    /** Returns false when [id] already exists (idempotent enqueue). */
    fun enqueue(id: String, printerId: String, priority: JobPriority = JobPriority.NORMAL, notBeforeMs: Long = 0L): Boolean =
        synchronized(lock) {
            if (id.isBlank() || printerId.isBlank() || jobs.containsKey(id)) return false
            jobs[id] = QueuedJob(id, printerId, priority, notBeforeMs, ++seq, QueuedJobState.QUEUED)
            true
        }

    /** Next runnable job for [printerId], marked RUNNING; null if busy, paused, or nothing due. */
    fun takeNext(printerId: String): QueuedJob? = synchronized(lock) {
        if (printerId in pausedPrinters) return null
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
        val running = next.copy(state = QueuedJobState.RUNNING)
        jobs[next.id] = running
        running
    }

    /** Earliest scheduled start among waiting jobs of a printer, for timer wake-ups. */
    fun nextDueAt(printerId: String): Long? = synchronized(lock) {
        jobs.values.filter { it.printerId == printerId && it.state == QueuedJobState.QUEUED }
            .minOfOrNull { it.notBeforeMs }
    }

    fun complete(id: String): Boolean = finish(id, QueuedJobState.DONE)
    fun fail(id: String): Boolean = finish(id, QueuedJobState.FAILED)

    /** Cancels a waiting or paused job. A RUNNING job cannot be canceled here: it is already on the wire. */
    fun cancel(id: String): Boolean = synchronized(lock) {
        val j = jobs[id] ?: return false
        if (j.state != QueuedJobState.QUEUED && j.state != QueuedJobState.PAUSED) return false
        jobs[id] = j.copy(state = QueuedJobState.CANCELED)
        true
    }

    fun pauseJob(id: String): Boolean = move(id, QueuedJobState.QUEUED, QueuedJobState.PAUSED)
    fun resumeJob(id: String): Boolean = move(id, QueuedJobState.PAUSED, QueuedJobState.QUEUED)
    fun pausePrinter(printerId: String) { synchronized(lock) { pausedPrinters += printerId } }
    fun resumePrinter(printerId: String) { synchronized(lock) { pausedPrinters -= printerId } }
    fun isPrinterPaused(printerId: String) = synchronized(lock) { printerId in pausedPrinters }

    fun get(id: String): QueuedJob? = synchronized(lock) { jobs[id] }
    fun snapshot(printerId: String? = null): List<QueuedJob> = synchronized(lock) {
        jobs.values.filter { printerId == null || it.printerId == printerId }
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
        true
    }
}
