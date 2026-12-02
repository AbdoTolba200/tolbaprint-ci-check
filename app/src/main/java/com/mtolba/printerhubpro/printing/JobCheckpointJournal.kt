package com.mtolba.printerhubpro.printing

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Spec 34: per-job checkpoints so a crash or kill never causes a silent resend. */
enum class CheckpointStage {
    PREPARED,               // document built, nothing sent yet: safe to resume
    SENDING,                // bytes may have left the device
    ACCEPTED,               // printer acknowledged the job
    COMPLETED,
    FAILED,                 // provably failed before/while sending: user may retry
    INTERRUPTED_UNCERTAIN;  // app died during SENDING: may or may not have printed

    val terminal: Boolean get() = this == COMPLETED || this == FAILED
}

/**
 * Spec 34.2/34.8/34.9: progress at copy and page granularity, not one total counter.
 * A unit is one page of one copy: unit = (copyIndex - 1) * pagesPerCopy + pageIndex.
 * The three watermarks are monotonic maxima, so a late or out-of-order report can never
 * move them backwards and re-send a page that is already on paper.
 */
data class JobProgress(
    val copies: Int = 0,
    val pagesPerCopy: Int = 0,
    val lastSubmittedUnit: Int = 0,
    val lastAcceptedUnit: Int = 0,
    val lastConfirmedUnit: Int = 0
) {
    val totalUnits: Int get() = if (copies > 0 && pagesPerCopy > 0) copies * pagesPerCopy else 0

    /** Units the printer has not confirmed. Zero when the plan is unknown. */
    val remainingUnits: Int get() = if (totalUnits > 0) (totalUnits - lastConfirmedUnit).coerceAtLeast(0) else 0

    /** Submitted but never confirmed: these may or may not be on paper. */
    val uncertainUnits: Int get() = (lastSubmittedUnit - lastConfirmedUnit).coerceAtLeast(0)

    /** 1-based unit index, or -1 when the copy/page pair cannot exist in this plan. */
    fun unitOf(copyIndex: Int, pageIndex: Int): Int {
        if (pagesPerCopy <= 0 || copyIndex < 1 || pageIndex < 1) return -1
        if (copies > 0 && copyIndex > copies) return -1
        if (pageIndex > pagesPerCopy) return -1
        return (copyIndex - 1) * pagesPerCopy + pageIndex
    }

    fun copyOf(unit: Int): Int = if (pagesPerCopy > 0 && unit > 0) (unit - 1) / pagesPerCopy + 1 else 0

    fun pageOf(unit: Int): Int = if (pagesPerCopy > 0 && unit > 0) (unit - 1) % pagesPerCopy + 1 else 0

    companion object {
        /** null when the plan cannot describe real work (0 pages, 0 copies). */
        fun plan(copies: Int, pagesPerCopy: Int): JobProgress? =
            if (copies in 1..999 && pagesPerCopy >= 1) JobProgress(copies = copies, pagesPerCopy = pagesPerCopy) else null
    }
}

data class JobCheckpoint(
    val idempotencyKey: String,
    val printerId: String,
    val stage: CheckpointStage,
    val attempt: Int,
    val updatedAtMs: Long,
    val detail: String = "",
    val progress: JobProgress = JobProgress()
)

/**
 * What a resume planner needs to rebuild the unfinished part of a job (spec 34.2/34.5).
 * [confirmedUnits] is on paper, [uncertainUnits] may be, [remainingUnits] is not.
 */
data class ResumeCandidate(
    val idempotencyKey: String,
    val printerId: String,
    val stage: CheckpointStage,
    val attempt: Int,
    val progress: JobProgress,
    val detail: String
) {
    val confirmedUnits: Int get() = progress.lastConfirmedUnit
    val uncertainUnits: Int get() = progress.uncertainUnits
    val remainingUnits: Int get() = progress.remainingUnits
}

/** The user's choice after an interrupted or uncertain send. */
sealed class InterruptedChoice {
    /** Send the whole job again (may print duplicates of pages already out). */
    object ResendAll : InterruptedChoice()
    /** The caller submits a NEW job for pages N..end; this entry is closed. */
    data class ContinueFromPage(val page: Int) : InterruptedChoice()
    /** The caller submits a NEW job for exactly [range] ("3-7,9"); this entry is closed. */
    data class PageSelection(val range: String) : InterruptedChoice()
}

/** Refused submission: an earlier attempt may already have printed and the user must choose. */
class InterruptedSendException(val key: String, message: String) : IllegalStateException(message)

sealed class BeginDecision {
    data class Proceed(val checkpoint: JobCheckpoint) : BeginDecision()
    /** Same key already sent and acknowledged: do not send again. */
    data class AlreadySent(val checkpoint: JobCheckpoint) : BeginDecision()
    /** Same key is being sent right now by this process. */
    data class InFlight(val checkpoint: JobCheckpoint) : BeginDecision()
    /** Previous attempt died mid-send. Only an explicit user choice may resend. */
    data class NeedsUserConfirmation(val checkpoint: JobCheckpoint) : BeginDecision()
}

interface CheckpointStore {
    fun load(): List<JobCheckpoint>
    fun save(items: List<JobCheckpoint>)
}

class InMemoryCheckpointStore : CheckpointStore {
    private var items: List<JobCheckpoint> = emptyList()
    override fun load() = items
    override fun save(items: List<JobCheckpoint>) { this.items = items }
}

/** JSON file store; writes to a temp file then renames, so a crash never leaves a half file. */
class FileCheckpointStore(private val file: File) : CheckpointStore {
    override fun load(): List<JobCheckpoint> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val stage = runCatching { CheckpointStage.valueOf(o.optString("stage")) }.getOrNull() ?: continue
                    val key = o.optString("key")
                    if (key.isBlank()) continue
                    add(
                        JobCheckpoint(
                            key, o.optString("printerId"), stage,
                            o.optInt("attempt", 1), o.optLong("updatedAtMs"), o.optString("detail"),
                            readProgress(o.optJSONObject("progress"))
                        )
                    )
                }
            }
        }.getOrDefault(emptyList()) // corrupt file: start clean, never crash printing
    }

    override fun save(items: List<JobCheckpoint>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject().put("key", it.idempotencyKey).put("printerId", it.printerId)
                    .put("stage", it.stage.name).put("attempt", it.attempt)
                    .put("updatedAtMs", it.updatedAtMs).put("detail", it.detail)
                    .put(
                        "progress",
                        JSONObject().put("copies", it.progress.copies)
                            .put("pagesPerCopy", it.progress.pagesPerCopy)
                            .put("lastSubmittedUnit", it.progress.lastSubmittedUnit)
                            .put("lastAcceptedUnit", it.progress.lastAcceptedUnit)
                            .put("lastConfirmedUnit", it.progress.lastConfirmedUnit)
                    )
            )
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "checkpoint rename failed" }
        }
    }
}

/**
 * Reads a stored progress object. An entry written before per-unit progress existed, or a
 * corrupt one, reads as "no plan" rather than as invented progress.
 */
private fun readProgress(o: JSONObject?): JobProgress {
    if (o == null) return JobProgress()
    val copies = o.optInt("copies", 0)
    val pagesPerCopy = o.optInt("pagesPerCopy", 0)
    if (copies !in 1..999 || pagesPerCopy < 1) return JobProgress()
    return JobProgress(
        copies = copies,
        pagesPerCopy = pagesPerCopy,
        lastSubmittedUnit = o.optInt("lastSubmittedUnit", 0).coerceIn(0, copies * pagesPerCopy),
        lastAcceptedUnit = o.optInt("lastAcceptedUnit", 0).coerceIn(0, copies * pagesPerCopy),
        lastConfirmedUnit = o.optInt("lastConfirmedUnit", 0).coerceIn(0, copies * pagesPerCopy)
    )
}

class JobCheckpointJournal(
    private val store: CheckpointStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retentionMs: Long = 24L * 60 * 60 * 1000,
    /** A key acked within this window is a duplicate. Longer would block deliberate reprints of the same document. */
    private val sentDedupeMs: Long = 7_000L,
    private val maxEntries: Int = 200
) {
    private val lock = Any()
    private val items = LinkedHashMap<String, JobCheckpoint>()

    init {
        store.load().forEach { items[it.idempotencyKey] = it }
    }

    /** Call once at process start. SENDING becomes INTERRUPTED_UNCERTAIN; nothing is resent. */
    fun recoverAfterRestart(): List<JobCheckpoint> = synchronized(lock) {
        val now = clock()
        val changed = mutableListOf<JobCheckpoint>()
        items.values.toList().forEach {
            if (it.stage == CheckpointStage.SENDING) {
                val u = it.copy(
                    stage = CheckpointStage.INTERRUPTED_UNCERTAIN, updatedAtMs = now,
                    detail = "App stopped while sending. The job may or may not have printed."
                )
                items[it.idempotencyKey] = u
                changed += u
            }
        }
        persist()
        changed
    }

    fun begin(key: String, printerId: String): BeginDecision = synchronized(lock) {
        val existing = items[key]
        val now = clock()
        if (existing != null) {
            when (existing.stage) {
                CheckpointStage.SENDING -> return BeginDecision.InFlight(existing)
                CheckpointStage.ACCEPTED, CheckpointStage.COMPLETED ->
                    if (now - existing.updatedAtMs < sentDedupeMs) return BeginDecision.AlreadySent(existing)
                CheckpointStage.INTERRUPTED_UNCERTAIN -> return BeginDecision.NeedsUserConfirmation(existing)
                else -> {}
            }
        }
        // A PREPARED entry has already counted this attempt: resolveInterrupted/confirmResend bump
        // the counter when the user re-arms the key, and begin() used to bump it again, so one
        // resend was recorded as attempt 3. Nothing was sent for a PREPARED entry, so the number
        // stays as it is; a FAILED/ACCEPTED/COMPLETED entry starts a genuinely new attempt.
        val attempt = if (existing?.stage == CheckpointStage.PREPARED) {
            existing.attempt
        } else {
            (existing?.attempt ?: 0) + 1
        }
        val cp = JobCheckpoint(key, printerId, CheckpointStage.PREPARED, attempt, now)
        items[key] = cp
        persist()
        BeginDecision.Proceed(cp)
    }

    /** Explicit user decision to resend an uncertain job. Returns false if the key is not uncertain. */
    fun confirmResend(key: String): Boolean = synchronized(lock) {
        val cur = items[key] ?: return false
        if (cur.stage != CheckpointStage.INTERRUPTED_UNCERTAIN) return false
        items[key] = cur.copy(stage = CheckpointStage.PREPARED, attempt = cur.attempt + 1, updatedAtMs = clock(), detail = "User confirmed resend")
        persist()
        true
    }

    /**
     * Records the user's decision for an INTERRUPTED_UNCERTAIN entry. ResendAll re-arms the key
     * (same as confirmResend). ContinueFromPage closes the entry: the continuation is a different
     * job (different page range, so a different submission key) that the caller submits itself.
     */
    fun resolveInterrupted(key: String, choice: InterruptedChoice): Boolean = synchronized(lock) {
        val cur = items[key] ?: return false
        if (cur.stage != CheckpointStage.INTERRUPTED_UNCERTAIN) return false
        when (choice) {
            is InterruptedChoice.ResendAll -> {
                items[key] = cur.copy(
                    stage = CheckpointStage.PREPARED, attempt = cur.attempt + 1,
                    updatedAtMs = clock(), detail = "User chose to resend the whole job"
                )
            }
            is InterruptedChoice.ContinueFromPage -> {
                if (choice.page < 1) return false
                items[key] = cur.copy(
                    stage = CheckpointStage.FAILED, updatedAtMs = clock(),
                    detail = "User continued from page ${choice.page} as a new job"
                )
            }
            is InterruptedChoice.PageSelection -> {
                val range = choice.range.trim()
                if (range.isEmpty()) return false
                items[key] = cur.copy(
                    stage = CheckpointStage.FAILED, updatedAtMs = clock(),
                    detail = "User chose pages $range as a new job"
                )
            }
        }
        persist()
        true
    }

    fun markSending(key: String) = move(key, CheckpointStage.SENDING, setOf(CheckpointStage.PREPARED))
    fun markAccepted(key: String) = move(key, CheckpointStage.ACCEPTED, setOf(CheckpointStage.SENDING))
    fun markCompleted(key: String) = move(key, CheckpointStage.COMPLETED, setOf(CheckpointStage.SENDING, CheckpointStage.ACCEPTED))
    /** Transport reported an uncertain outcome (may have printed). Same state a restart would produce. */
    fun markUncertain(key: String, detail: String) =
        move(key, CheckpointStage.INTERRUPTED_UNCERTAIN, setOf(CheckpointStage.SENDING), detail)
    fun markFailed(key: String, detail: String) =
        move(key, CheckpointStage.FAILED, setOf(CheckpointStage.PREPARED, CheckpointStage.SENDING, CheckpointStage.ACCEPTED), detail)

    // ---- Spec 34.2/34.8/34.9: per-copy, per-page progress ----

    /**
     * Records how big the job is: [copies] copies of [pagesPerCopy] pages. Returns false when the
     * plan is impossible or the entry is already finished, so a stale caller cannot reopen it.
     */
    fun setPlan(key: String, copies: Int, pagesPerCopy: Int): Boolean = synchronized(lock) {
        val cur = items[key] ?: return false
        if (cur.stage.terminal) return false
        val plan = JobProgress.plan(copies, pagesPerCopy) ?: return false
        items[key] = cur.copy(progress = plan, updatedAtMs = clock())
        persist()
        true
    }

    /** One page of one copy was written to the transport. */
    fun recordUnitSubmitted(key: String, copyIndex: Int, pageIndex: Int): Boolean =
        recordUnit(key, copyIndex, pageIndex) { p, unit ->
            p.copy(lastSubmittedUnit = maxOf(p.lastSubmittedUnit, unit))
        }

    /** The printer acknowledged this page (IPP/job-sheet evidence), not just the socket write. */
    fun recordUnitAccepted(key: String, copyIndex: Int, pageIndex: Int): Boolean =
        recordUnit(key, copyIndex, pageIndex) { p, unit ->
            p.copy(lastAcceptedUnit = maxOf(p.lastAcceptedUnit, unit))
        }

    /** The printer confirmed this page came out. The only watermark that may claim paper. */
    fun recordUnitConfirmed(key: String, copyIndex: Int, pageIndex: Int): Boolean =
        recordUnit(key, copyIndex, pageIndex) { p, unit ->
            p.copy(lastConfirmedUnit = maxOf(p.lastConfirmedUnit, unit))
        }

    fun progressOf(key: String): JobProgress? = synchronized(lock) { items[key]?.progress }

    /**
     * Spec 34.5 read seam: every job that is not finished, with its progress, so a resume
     * planner can rebuild only what is missing. Finished jobs are not resumable and are left out.
     */
    fun resumeCandidates(): List<ResumeCandidate> = synchronized(lock) {
        items.values.filter { !it.stage.terminal }.map {
            ResumeCandidate(it.idempotencyKey, it.printerId, it.stage, it.attempt, it.progress, it.detail)
        }
    }

    private fun recordUnit(
        key: String,
        copyIndex: Int,
        pageIndex: Int,
        apply: (JobProgress, Int) -> JobProgress
    ): Boolean = synchronized(lock) {
        val cur = items[key] ?: return false
        val progress = cur.progress
        val unit = progress.unitOf(copyIndex, pageIndex)
        if (unit <= 0) return false
        val next = apply(progress, unit)
        if (next == progress) return true // already recorded: nothing to write
        items[key] = cur.copy(progress = next, updatedAtMs = clock())
        persist()
        true
    }

    fun get(key: String): JobCheckpoint? = synchronized(lock) { items[key] }
    fun pendingUserDecisions(): List<JobCheckpoint> = synchronized(lock) {
        items.values.filter { it.stage == CheckpointStage.INTERRUPTED_UNCERTAIN }
    }
    fun resumable(): List<JobCheckpoint> = synchronized(lock) {
        items.values.filter { it.stage == CheckpointStage.PREPARED }
    }

    /**
     * The entries that are on their way out right now: stage SENDING and nothing else. This is the
     * set a caller compares against the live queue, because it is the only stage that means "bytes
     * have gone to a printer and the outcome is not known yet". A PREPARED entry has not been sent,
     * ACCEPTED/COMPLETED are finished with, and INTERRUPTED_UNCERTAIN is a decision for the user, not
     * a job in flight.
     */
    fun active(): List<JobCheckpoint> = synchronized(lock) {
        items.values.filter { it.stage == CheckpointStage.SENDING }
    }

    private fun move(key: String, to: CheckpointStage, from: Set<CheckpointStage>, detail: String = ""): Boolean =
        synchronized(lock) {
            val cur = items[key] ?: return false
            if (cur.stage !in from) return false
            items[key] = cur.copy(stage = to, updatedAtMs = clock(), detail = detail.ifBlank { cur.detail })
            persist()
            true
        }

    private fun persist() {
        val now = clock()
        items.values.removeAll { it.stage.terminal && now - it.updatedAtMs >= retentionMs }
        while (items.size > maxEntries) {
            val oldest = items.values.filter { it.stage.terminal }.minByOrNull { it.updatedAtMs }
                ?: items.values.minByOrNull { it.updatedAtMs } ?: break
            items.remove(oldest.idempotencyKey)
        }
        store.save(items.values.toList())
    }
}
