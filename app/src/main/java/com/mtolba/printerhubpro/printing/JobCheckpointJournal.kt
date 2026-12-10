package com.mtolba.printerhubpro.printing

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Spec 34: per-job checkpoints so a crash or kill never causes a silent resend. */
/**
 * Spec 34.1's state table, not a three-state simplification of it.
 *
 * Prepared, Sent, Accepted/Queued, Printing, Completed-Confirmed, Failed, Unknown/Uncertain. Only
 * [COMPLETED] and [FAILED] are terminal: a job the printer accepted, is printing, or whose fate
 * nobody can see is still an open question about paper, and treating any of them as done is how the
 * app ends up telling the user something printed when all it knows is that it was handed over.
 */
enum class CheckpointStage {
    PREPARED,               // document built, nothing sent yet: safe to resume
    SENDING,                // Sent: bytes may have left the device
    ACCEPTED,               // Accepted/Queued: printer acknowledged the job, no paper evidence
    PRINTING,               // Printing: the printer reports the job is executing
    COMPLETED,              // Completed - Confirmed: printer evidence that it finished
    FAILED,                 // provably failed before/while sending: user may retry
    /**
     * Unknown/Uncertain: the job's paper outcome is not established. One state, several causes -
     * the app died mid-send, the printer purged the job, the status could not be read. The cause
     * belongs in the detail string, not in the state: two stages that both mean "we do not know"
     * is how one of them gets dropped from a switch six months from now.
     */
    UNKNOWN;

    val terminal: Boolean get() = this == COMPLETED || this == FAILED

    /** True while the job's paper outcome is not established either way. */
    val uncertain: Boolean get() = this == UNKNOWN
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
    /**
     * 34.2: the last unit the printer acknowledged page by page. Zero means nothing was ever reported
     * that way, which is every job this app sends today: IPP reports job state for the job, not a
     * per-page acknowledgement, and no other transport reports one either.
     *
     * Why a zero is safe, in the code that reads it. PrintRecoveryPlanner.kt:394, in fromJournalUnits,
     * computes inFlight = maxOf(lastSubmittedUnit, lastAcceptedUnit).coerceIn(confirmed, total), and the
     * classification at :399-:403 makes a unit CONFIRMED up to confirmed, UNKNOWN up to inFlight, and
     * NOT_STARTED after it. Accepted is only ever the other operand of that max, never a fact on its
     * own, so a permanent zero changes nothing while submitted advances: a written page lands in
     * UNKNOWN, which the planner keeps in its ask-the-user bucket (:144-:150), not in the NOT_STARTED
     * set a reprint offers.
     *
     * If a per-page acknowledgement source ever appears, this zero stops meaning "nothing accepted": it
     * then means "nothing accepted yet", accepted units start separating from submitted ones, and the
     * planner's UNKNOWN bucket at :144-:150 is the thing to re-check before anything relies on it.
     */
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
    val progress: JobProgress = JobProgress(),
    /**
     * Spec 32/34: what the job needed, recorded while the decision was still in hand.
     *
     * null is the only honest value for a checkpoint written before needs were stored, and for one
     * whose needs were never recorded: [PrintRecoveryPlanBridge] reports that as NeedsNotRecorded, and
     * an empty set of needs must never stand in for it. A record that is present but cannot describe
     * a job ([RecordedJobNeeds.toJobNeeds] returns null) is read the same way, because a recovery that
     * invents a copy count is a job resent with settings nobody chose.
     */
    val needs: RecordedJobNeeds? = null,
    /**
     * 36.4: one job split across printers writes one checkpoint per part (one key each, one printer
     * each). [groupKey] is what ties the parts together. null means the job is not split, and an old
     * file without the field reads exactly like that.
     */
    val groupKey: String? = null,
    /** Position of this part inside [groupKey]. null whenever [groupKey] is null. */
    val partIndex: Int? = null,
    /**
     * 34.25: what the user answered to a recovery plan, oldest first. Append-only: a later answer
     * never replaces an earlier one, because the audit has to show both. Empty means never asked.
     */
    val approvals: List<RecordedApproval> = emptyList(),
    /**
     * 34.2: whether a plan was actually written for this key.
     *
     * [progress] is non-nullable with a default, so a plan that was never written and a plan of zero
     * copies look the same in it. This flag is the journal's own answer to "has a plan been written",
     * and it is the only thing [runJournaled] may guard the write on. Records written before the flag
     * existed fall back to the plan's own copy count on load, so an old file keeps its protection.
     */
    val hasPlan: Boolean = false,
    /**
     * 34.4: when the job was actually written to the printer. 0 means it never got that far, which is not
     * the same as "sent at the epoch" - nothing may read a 0 as a time.
     */
    val submittedAtMs: Long = 0L,
    /**
     * 34.4: which source the last piece of evidence came from, e.g. the printer's own job-state answer.
     * Blank means no source was recorded, never "the app decided it".
     */
    val evidenceSource: String = "",
    /** 34.4: every acceptance the printer gave for this key, oldest first. Empty means it never answered. */
    val acceptanceReplies: List<RecordedAcceptance> = emptyList()
)

enum class ApprovalAnswer { APPROVED, DECLINED }

/**
 * 34.4: one reply the printer gave when it took the job.
 *
 * [printerJobId] is the handle the printer gave it, blank when the answer carried none - the journal keeps
 * what the printer said, not what the app hoped. [stage] is the checkpoint stage that reply moved the job to.
 */
data class RecordedAcceptance(
    val atMs: Long,
    val stage: CheckpointStage,
    val printerJobId: String = ""
)

/** 34.25: one answer the user gave to a recovery plan, with the plan's own audit lines at that moment. */
data class RecordedApproval(
    val answer: ApprovalAnswer,
    val atMs: Long,
    /** The alternative printer the plan proposed and the answer was about; null when the plan used the original. */
    val alternativePrinterId: String? = null,
    /** PrintRecoveryPlanner.Plan.audit as it stood when the user answered. */
    val planAudit: List<String> = emptyList()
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
    val detail: String,
    /** 36.4: set when this candidate is one part of a job split across printers. */
    val groupKey: String? = null,
    val partIndex: Int? = null
) {
    val confirmedUnits: Int get() = progress.lastConfirmedUnit
    val uncertainUnits: Int get() = progress.uncertainUnits
    val remainingUnits: Int get() = progress.remainingUnits
}

/** 36.4: the state of a job split across printers, derived only from its recorded parts. */
data class GroupStatus(
    val groupKey: String,
    val parts: List<JobCheckpoint>,
    /** Parts that are not finished, in part order. Each must be resumed on its own printer. */
    val unfinished: List<JobCheckpoint>,
    /** Parts the user has to decide on before anything is resent (the send may have printed). */
    val uncertain: List<JobCheckpoint>,
    /** True when no part is still open. A failed part counts as closed here, so check [failed] before saying "done". */
    val finished: Boolean,
    /** Parts that ended in FAILED: their share did not print and nothing else will print it. */
    val failed: List<JobCheckpoint>
) {
    /** The printers involved, in part order, without repeats. */
    val printerIds: List<String> get() = parts.map { it.printerId }.distinct()

    companion object {
        fun of(groupKey: String, parts: List<JobCheckpoint>): GroupStatus = GroupStatus(
            groupKey = groupKey,
            parts = parts,
            unfinished = parts.filter { !it.stage.terminal },
            uncertain = parts.filter { it.stage.uncertain },
            finished = parts.all { it.stage.terminal },
            failed = parts.filter { it.stage == CheckpointStage.FAILED }
        )
    }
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
                    val rawStage = o.optString("stage")
                    // Entries written before the states were folded stored INTERRUPTED_UNCERTAIN for
                    // the same uncertainty. Map it instead of dropping the entry.
                    val stage = runCatching {
                        if (rawStage == "INTERRUPTED_UNCERTAIN") CheckpointStage.UNKNOWN
                        else CheckpointStage.valueOf(rawStage)
                    }.getOrNull() ?: continue
                    val key = o.optString("key")
                    if (key.isBlank()) continue
                    add(
                        JobCheckpoint(
                            key, o.optString("printerId"), stage,
                            o.optInt("attempt", 1), o.optLong("updatedAtMs"), o.optString("detail"),
                            readProgress(o.optJSONObject("progress")),
                            readNeeds(o.optJSONObject("needs")),
                            o.optString("groupKey").ifBlank { null },
                            if (o.has("partIndex")) o.optInt("partIndex") else null,
                            readApprovals(o.optJSONArray("approvals")),
                            hasPlan = if (o.has("hasPlan")) o.optBoolean("hasPlan")
                            else readProgress(o.optJSONObject("progress")).copies > 0,
                            submittedAtMs = o.optLong("submittedAtMs", 0L),
                            evidenceSource = o.optString("evidenceSource"),
                            acceptanceReplies = readAcceptances(o.optJSONArray("acceptanceReplies"))
                        )
                    )
                }
            }
        }.getOrDefault(emptyList()) // corrupt file: start clean, never crash printing
    }

    override fun save(items: List<JobCheckpoint>) {
        val arr = JSONArray()
        items.forEach {
            val entry = JSONObject().put("key", it.idempotencyKey).put("printerId", it.printerId)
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
            // Only when the needs were really recorded. An absent key means "not recorded", which is
            // a different answer from a record whose every field is unknown, and only one of the two
            // may ever become an empty plan.
            it.needs?.let { needs -> entry.put("needs", writeNeeds(needs)) }
            it.groupKey?.let { g -> entry.put("groupKey", g) }
            it.partIndex?.let { n -> entry.put("partIndex", n) }
            if (it.approvals.isNotEmpty()) entry.put("approvals", writeApprovals(it.approvals))
            entry.put("hasPlan", it.hasPlan)
            // 34.4: written only when it happened, so an absent key keeps meaning "not recorded".
            if (it.submittedAtMs > 0L) entry.put("submittedAtMs", it.submittedAtMs)
            if (it.evidenceSource.isNotBlank()) entry.put("evidenceSource", it.evidenceSource)
            if (it.acceptanceReplies.isNotEmpty()) entry.put("acceptanceReplies", writeAcceptances(it.acceptanceReplies))
            arr.put(entry)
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

private fun writeApprovals(list: List<RecordedApproval>): JSONArray {
    val arr = JSONArray()
    list.forEach { a ->
        val o = JSONObject().put("answer", a.answer.name).put("atMs", a.atMs)
        a.alternativePrinterId?.let { o.put("alternativePrinterId", it) }
        o.put("planAudit", JSONArray().also { lines -> a.planAudit.forEach { lines.put(it) } })
        arr.put(o)
    }
    return arr
}

/** Entries with an unreadable answer are skipped; nothing is invented to fill them. */
private fun readApprovals(arr: JSONArray?): List<RecordedApproval> {
    if (arr == null) return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val answer = runCatching { ApprovalAnswer.valueOf(o.optString("answer")) }.getOrNull() ?: continue
            val lines = o.optJSONArray("planAudit")
            add(
                RecordedApproval(
                    answer = answer,
                    atMs = o.optLong("atMs"),
                    alternativePrinterId = o.optString("alternativePrinterId").ifBlank { null },
                    planAudit = if (lines == null) emptyList() else (0 until lines.length()).map { lines.optString(it) }
                )
            )
        }
    }
}

private fun writeAcceptances(list: List<RecordedAcceptance>): JSONArray {
    val arr = JSONArray()
    list.forEach { a ->
        val o = JSONObject().put("atMs", a.atMs).put("stage", a.stage.name)
        if (a.printerJobId.isNotBlank()) o.put("printerJobId", a.printerJobId)
        arr.put(o)
    }
    return arr
}

/** A reply whose stage cannot be read is skipped: an acceptance with no state is not an acceptance. */
private fun readAcceptances(arr: JSONArray?): List<RecordedAcceptance> {
    if (arr == null) return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val stage = runCatching { CheckpointStage.valueOf(o.optString("stage")) }.getOrNull() ?: continue
            add(RecordedAcceptance(atMs = o.optLong("atMs"), stage = stage, printerJobId = o.optString("printerJobId")))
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

/**
 * Reads a stored needs object. Absent means "never recorded" and stays null: the state
 * [PrintRecoveryPlanBridge] reports as NeedsNotRecorded. A field the writer did not know is absent
 * too, and reads as unknown rather than as a default.
 */
internal fun readNeeds(o: JSONObject?): RecordedJobNeeds? {
    if (o == null) return null
    return RecordedJobNeeds(
        pages = o.intOrNull("pages"),
        copies = o.intOrNull("copies"),
        colorContent = o.booleanOrNull("colorContent"),
        wantsDuplex = o.booleanOrNull("wantsDuplex"),
        mediaSize = o.stringOrNull("mediaSize"),
        mediaType = o.stringOrNull("mediaType"),
        quality = o.stringOrNull("quality"),
        selectedPages = o.intOrNull("selectedPages"),
        orientation = o.stringOrNull("orientation"),
        pageSizes = o.optJSONArray("pageSizes")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { v -> v.isNotBlank() } }.takeIf { it.isNotEmpty() } },
        pageSizesIncludeUnknown = o.booleanOrNull("pageSizesIncludeUnknown"),
        // 32.2 / 32.3 / 29.2: absent in a record written before these keys existed, and absent reads
        // as unknown - never as a default. An older record therefore means exactly what it meant.
        pageOrientations = o.optJSONArray("pageOrientations")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { v -> v.isNotBlank() } }.takeIf { it.isNotEmpty() } },
        marginsMm = o.intOrNull("marginsMm"),
        scaling = o.stringOrNull("scaling"),
        scalingPercent = o.intOrNull("scalingPercent"),
        fileType = o.stringOrNull("fileType"),
        // 813: absent in a record written before this key existed, and absent reads as not recorded.
        finishing = o.stringOrNull("finishing")
    )
}

/**
 * Writes only the fields that were decided: an absent field is unknown, never a default.
 *
 * This is the one writer for a [RecordedJobNeeds]. The checkpoint store here and the decision record
 * in [com.mtolba.printerhubpro.repo.PrinterRepository] both call it, so the two stored records cannot
 * describe the same job with two different shapes.
 */
internal fun writeNeeds(needs: RecordedJobNeeds): JSONObject {
    val o = JSONObject()
    needs.pages?.let { o.put("pages", it) }
    needs.copies?.let { o.put("copies", it) }
    needs.colorContent?.let { o.put("colorContent", it) }
    needs.wantsDuplex?.let { o.put("wantsDuplex", it) }
    needs.mediaSize?.let { o.put("mediaSize", it) }
    needs.mediaType?.let { o.put("mediaType", it) }
    needs.quality?.let { o.put("quality", it) }
    needs.selectedPages?.let { o.put("selectedPages", it) }
    needs.orientation?.let { o.put("orientation", it) }
    needs.pageSizes?.takeIf { it.isNotEmpty() }?.let { o.put("pageSizes", org.json.JSONArray(it)) }
    needs.pageSizesIncludeUnknown?.let { o.put("pageSizesIncludeUnknown", it) }
    needs.pageOrientations?.takeIf { it.isNotEmpty() }?.let { o.put("pageOrientations", org.json.JSONArray(it)) }
    needs.marginsMm?.let { o.put("marginsMm", it) }
    needs.scaling?.let { o.put("scaling", it) }
    needs.scalingPercent?.let { o.put("scalingPercent", it) }
    needs.fileType?.let { o.put("fileType", it) }
    needs.finishing?.let { o.put("finishing", it) }
    return o
}

// optInt/optBoolean cannot tell a stored false from an absent key, and here that difference is the
// whole point: absent is "never decided", false is "decided, one side".
private fun JSONObject.intOrNull(name: String): Int? =
    if (has(name) && !isNull(name)) optInt(name) else null

private fun JSONObject.booleanOrNull(name: String): Boolean? =
    if (has(name) && !isNull(name)) optBoolean(name) else null

private fun JSONObject.stringOrNull(name: String): String? =
    if (has(name) && !isNull(name)) optString(name).takeIf { it.isNotEmpty() } else null

class JobCheckpointJournal(
    private val store: CheckpointStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retentionMs: Long = 24L * 60 * 60 * 1000,
    /** A key acked within this window is a duplicate. Longer would block deliberate reprints of the same document. */
    private val sentDedupeMs: Long = 7_000L,
    private val maxEntries: Int = 200
) {
    companion object {
        /**
         * One monitor for every journal in the process, because there is one file.
         *
         * Two writers share files/job_checkpoints.json: the activity's repository writes the send, and
         * the live-status service's repository writes the printer's answers. Each keeps its own in-memory
         * map, so a read-merge-write from one can land between another's read and its write and drop the
         * other's entry - and that loss would read exactly like a job that never completed. One monitor
         * makes every mutation and its persist atomic across instances, so the merge is safe by
         * construction instead of by timing.
         */
        private val lock = Any()
    }
    private val items = LinkedHashMap<String, JobCheckpoint>()

    /**
     * 38.14: keys whose begin() already returned Proceed in THIS process and have not moved on yet.
     * A PREPARED entry is also what a user's resend leaves behind and what a restart finds, and both
     * must still proceed once; only a second begin() in the same process, before the first one has
     * moved the entry on, is a duplicate. In memory on purpose: a new process starts with none.
     */
    private val claimed = HashSet<String>()

    init {
        store.load().forEach { items[it.idempotencyKey] = it }
    }

    /** Call once at process start. SENDING becomes UNKNOWN (cause: interrupted send); nothing is resent. */
    fun recoverAfterRestart(): List<JobCheckpoint> = synchronized(lock) {
        val now = clock()
        val changed = mutableListOf<JobCheckpoint>()
        items.values.toList().forEach {
            if (it.stage == CheckpointStage.SENDING) {
                val u = it.copy(
                    stage = CheckpointStage.UNKNOWN, updatedAtMs = now,
                    detail = "App stopped while sending. The job may or may not have printed."
                )
                items[it.idempotencyKey] = u
                changed += u
            }
        }
        persist(changed.map { it.idempotencyKey })
        changed
    }

    fun begin(key: String, printerId: String, groupKey: String? = null, partIndex: Int? = null): BeginDecision = synchronized(lock) {
        val existing = freshest(key)
        val now = clock()
        if (existing != null) {
            when (existing.stage) {
                CheckpointStage.SENDING -> return BeginDecision.InFlight(existing)
                CheckpointStage.ACCEPTED, CheckpointStage.COMPLETED ->
                    if (now - existing.updatedAtMs < sentDedupeMs) return BeginDecision.AlreadySent(existing)
                CheckpointStage.UNKNOWN,
                CheckpointStage.PRINTING -> return BeginDecision.NeedsUserConfirmation(existing)
                else -> {}
            }
        }
        if (existing?.stage == CheckpointStage.PREPARED && key in claimed) return BeginDecision.InFlight(existing)
        // A PREPARED entry has already counted this attempt: resolveInterrupted/confirmResend bump
        // the counter when the user re-arms the key, and begin() used to bump it again, so one
        // resend was recorded as attempt 3. Nothing was sent for a PREPARED entry, so the number
        // stays as it is; a FAILED/ACCEPTED/COMPLETED entry starts a genuinely new attempt.
        val attempt = if (existing?.stage == CheckpointStage.PREPARED) {
            existing.attempt
        } else {
            (existing?.attempt ?: 0) + 1
        }
        val cp = JobCheckpoint(key, printerId, CheckpointStage.PREPARED, attempt, now, groupKey = groupKey, partIndex = partIndex)
        items[key] = cp
        claimed += key
        persist(listOf(key))
        BeginDecision.Proceed(cp)
    }

    /** Explicit user decision to resend an uncertain job. Returns false if the key is not uncertain. */
    fun confirmResend(key: String): Boolean = synchronized(lock) {
        val cur = freshest(key) ?: return false
        if (cur.stage != CheckpointStage.UNKNOWN) return false
        items[key] = cur.copy(stage = CheckpointStage.PREPARED, attempt = cur.attempt + 1, updatedAtMs = clock(), detail = "User confirmed resend")
        persist(listOf(key))
        true
    }

    /**
     * Records the user's decision for an UNKNOWN entry (cause: interrupted send). ResendAll re-arms the key
     * (same as confirmResend). ContinueFromPage closes the entry: the continuation is a different
     * job (different page range, so a different submission key) that the caller submits itself.
     */
    fun resolveInterrupted(key: String, choice: InterruptedChoice): Boolean = synchronized(lock) {
        val cur = freshest(key) ?: return false
        if (cur.stage != CheckpointStage.UNKNOWN) return false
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
        persist(listOf(key))
        true
    }

    fun markSending(key: String) = move(key, CheckpointStage.SENDING, setOf(CheckpointStage.PREPARED))

    /**
     * 34.4: the printer took the job. [printerJobId] is its own handle for it, when the answer carried one,
     * and [source] is where the acceptance came from. Both are recorded as given; neither is inferred.
     */
    fun markAccepted(key: String, printerJobId: String = "", source: String = "") =
        move(key, CheckpointStage.ACCEPTED, setOf(CheckpointStage.SENDING), source = source, acceptedAs = printerJobId)

    /** The printer says it is executing the job. Still not evidence that paper came out. */
    fun markPrinting(key: String, source: String = "") =
        move(key, CheckpointStage.PRINTING, setOf(CheckpointStage.ACCEPTED), source = source)

    /**
     * 34.22 / 34.24: the job vanished from the printer's queue or its status could not be read, so
     * whether it printed is unknown. Non-terminal, never auto-resent, and it asks the user.
     */
    fun markUnknown(key: String, detail: String) = move(
        key,
        CheckpointStage.UNKNOWN,
        setOf(
            CheckpointStage.SENDING,
            CheckpointStage.ACCEPTED,
            CheckpointStage.PRINTING
        ),
        detail
    )

    /**
     * 34.7: completion from evidence the printer finished the job, never from a successful submit.
     * The evidence string is required: a blank one is the same guess as no evidence at all.
     */
    fun markCompletedConfirmed(key: String, evidence: String, source: String = ""): Boolean {
        if (evidence.isBlank()) return false
        return move(
            key,
            CheckpointStage.COMPLETED,
            setOf(CheckpointStage.ACCEPTED, CheckpointStage.SENDING, CheckpointStage.PRINTING),
            evidence,
            source
        )
    }
    /** Transport reported an uncertain outcome (may have printed). Same state a restart would produce. */
    fun markUncertain(key: String, detail: String) =
        move(key, CheckpointStage.UNKNOWN, setOf(CheckpointStage.SENDING), detail)
    fun markFailed(key: String, detail: String) =
        move(key, CheckpointStage.FAILED, setOf(CheckpointStage.PREPARED, CheckpointStage.SENDING, CheckpointStage.ACCEPTED), detail)

    // ---- Spec 34.2/34.8/34.9: per-copy, per-page progress ----

    /**
     * Records how big the job is: [copies] copies of [pagesPerCopy] pages. Returns false when the
     * plan is impossible or the entry is already finished, so a stale caller cannot reopen it.
     */
    fun setPlan(key: String, copies: Int, pagesPerCopy: Int): Boolean = synchronized(lock) {
        val cur = freshest(key) ?: return false
        if (cur.stage.terminal) return false
        val plan = JobProgress.plan(copies, pagesPerCopy) ?: return false
        items[key] = cur.copy(progress = plan, hasPlan = true, updatedAtMs = clock())
        persist(listOf(key))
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
     * 34.2: whether a plan has been written for this key. The answer [runJournaled] guards on.
     *
     * [progressOf] cannot answer it: it returns the non-nullable default for a key that has no plan, so
     * "no plan" and "a plan of zero" are the same value there.
     */
    fun hasPlan(key: String): Boolean = synchronized(lock) { items[key]?.hasPlan == true }

    /**
     * Spec 32/34: records what the job needs, so a recovery can plan from it instead of answering
     * NeedsNotRecorded for every job this app writes.
     *
     * Call it between [begin] and [markSending]: the needs are part of what the job is, and a job that
     * goes out without them cannot be recovered later. Returns false for a key that does not exist or
     * is already finished - a terminal checkpoint is a closed record, and rewriting its needs would
     * change what happened after the fact.
     *
     * The checkpoint's timestamp is deliberately left alone: it belongs to the stage, and moving it
     * would widen the duplicate-submission window [sentDedupeMs] measures.
     */
    fun recordNeeds(key: String, needs: RecordedJobNeeds): Boolean = synchronized(lock) {
        val cur = freshest(key) ?: return false
        if (cur.stage.terminal) return false
        if (cur.needs == needs) return true
        items[key] = cur.copy(needs = needs)
        persist(listOf(key))
        true
    }

    /**
     * 36.4: attaches a group to a checkpoint that was begun without one, so the original job is
     * counted with the recovery parts that follow it. Returns true when the checkpoint now carries
     * exactly ([groupKey], [partIndex]), including when it already did. Returns false, and changes
     * nothing, for an unknown key, a blank [groupKey], or a checkpoint that already belongs to a
     * different group or holds a different part index in the same group: a part is never re-homed.
     * Works on a finished checkpoint too, since this adds a link and does not rewrite what happened.
     * The checkpoint's timestamp is left alone, for the same reason as [recordNeeds].
     */
    fun assignGroup(key: String, groupKey: String, partIndex: Int = 0): Boolean = synchronized(lock) {
        if (groupKey.isBlank() || partIndex < 0) return false
        val cur = freshest(key) ?: return false
        if (cur.groupKey != null) return cur.groupKey == groupKey && cur.partIndex == partIndex
        if (items.values.any { it.groupKey == groupKey && it.partIndex == partIndex }) return false
        items[key] = cur.copy(groupKey = groupKey, partIndex = partIndex)
        persist(listOf(key))
        true
    }

    /**
     * 34.25: records the user's answer to a recovery plan on the checkpoint it was about. Append-only
     * and allowed on any stage, a finished one included, because the answer is part of the history and
     * changes nothing about what happened. Returns false for an unknown key. The checkpoint's stage and
     * timestamp are left alone.
     */
    fun recordApproval(
        key: String,
        answer: ApprovalAnswer,
        alternativePrinterId: String? = null,
        planAudit: List<String> = emptyList()
    ): Boolean = synchronized(lock) {
        val cur = freshest(key) ?: return false
        val entry = RecordedApproval(answer, clock(), alternativePrinterId?.takeIf { it.isNotBlank() }, planAudit)
        items[key] = cur.copy(approvals = cur.approvals + entry)
        persist(listOf(key))
        true
    }

    /** The answers recorded for [key], oldest first. Empty when none, or for an unknown key. */
    fun approvalsOf(key: String): List<RecordedApproval> = synchronized(lock) { items[key]?.approvals.orEmpty() }

    /** The needs recorded for [key], or null when none were: never an empty set of needs. */
    fun recordedNeeds(key: String): RecordedJobNeeds? = synchronized(lock) { items[key]?.needs }

    /**
     * Spec 34.5 read seam: every job that is not finished, with its progress, so a resume
     * planner can rebuild only what is missing. Finished jobs are not resumable and are left out.
     */
    fun resumeCandidates(): List<ResumeCandidate> = synchronized(lock) {
        items.values.filter { !it.stage.terminal }.map {
            ResumeCandidate(it.idempotencyKey, it.printerId, it.stage, it.attempt, it.progress, it.detail, it.groupKey, it.partIndex)
        }
    }

    private fun recordUnit(
        key: String,
        copyIndex: Int,
        pageIndex: Int,
        apply: (JobProgress, Int) -> JobProgress
    ): Boolean = synchronized(lock) {
        val cur = freshest(key) ?: return false
        val progress = cur.progress
        val unit = progress.unitOf(copyIndex, pageIndex)
        if (unit <= 0) return false
        val next = apply(progress, unit)
        if (next == progress) return true // already recorded: nothing to write
        items[key] = cur.copy(progress = next, updatedAtMs = clock())
        persist(listOf(key))
        true
    }

    fun get(key: String): JobCheckpoint? = synchronized(lock) { items[key] }

    /**
     * 36.4: every part recorded under [groupKey], finished ones included, ordered by part index
     * (parts without an index last, in the order they were written). Empty for an unknown or blank key.
     * Finished parts are kept on purpose: a resume must know which printer already has its share.
     */
    fun partsOf(groupKey: String): List<JobCheckpoint> = synchronized(lock) {
        if (groupKey.isBlank()) emptyList()
        else items.values.filter { it.groupKey == groupKey }.sortedBy { it.partIndex ?: Int.MAX_VALUE }
    }

    /**
     * 36.4: one answer for a split job, built from its parts. Nothing is inferred: a part in an
     * uncertain stage keeps the whole job uncertain, and a job with no recorded part is null.
     */
    fun groupStatus(groupKey: String): GroupStatus? = synchronized(lock) {
        val parts = partsOf(groupKey)
        if (parts.isEmpty()) null else GroupStatus.of(groupKey, parts)
    }
    fun pendingUserDecisions(): List<JobCheckpoint> = synchronized(lock) {
        items.values.filter { it.stage.uncertain }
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

    private fun move(
        key: String,
        to: CheckpointStage,
        from: Set<CheckpointStage>,
        detail: String = "",
        /** 34.4: the source of the evidence this move rests on. Blank keeps whatever was recorded before. */
        source: String = "",
        /** 34.4: the printer's handle for the job, when the move to ACCEPTED came from its answer. */
        acceptedAs: String = ""
    ): Boolean =
        synchronized(lock) {
            // The poll that moves a checkpoint runs in a different repository instance from the one that
            // wrote it, and each instance keeps its own in-memory map over the same file. Without this
            // merge the second instance finds no entry and writes nothing - the printer's own answer for a
            // job this app sent would be dropped (gate run 48253756875). Newer on disk wins over older in
            // memory, so a stale instance cannot move a checkpoint backwards.
            val cur = freshest(key) ?: return false
            if (cur.stage !in from) return false
            claimed.remove(key)
            val now = clock()
            items[key] = cur.copy(
                stage = to,
                updatedAtMs = now,
                detail = detail.ifBlank { cur.detail },
                // 34.4: the first time the job is written to the printer, not the last: a retry does not
                // rewrite when the job was handed over.
                submittedAtMs = if (to == CheckpointStage.SENDING && cur.submittedAtMs <= 0L) now else cur.submittedAtMs,
                evidenceSource = source.ifBlank { cur.evidenceSource },
                acceptanceReplies = if (to == CheckpointStage.ACCEPTED) {
                    cur.acceptanceReplies + RecordedAcceptance(atMs = now, stage = to, printerJobId = acceptedAs)
                } else {
                    cur.acceptanceReplies
                }
            )
        persist(listOf(key))
            true
        }

    /**
     * 36.4: a split job is pruned as a unit. Its parts are kept until EVERY part is terminal and the
     * newest of them is [retentionMs] old; then the whole group goes at once. A finished sibling is
     * never dropped while a failed or open part survives, because the group would then misreport.
     */
    private fun removableUnits(): List<Pair<Long, List<String>>> {
        val units = mutableListOf<Pair<Long, List<String>>>()
        items.values.filter { it.groupKey == null && it.stage.terminal }
            .forEach { units += it.updatedAtMs to listOf(it.idempotencyKey) }
        items.values.filter { it.groupKey != null }.groupBy { it.groupKey }.values
            .filter { parts -> parts.all { it.stage.terminal } }
            .forEach { parts -> units += parts.maxOf { it.updatedAtMs } to parts.map { it.idempotencyKey } }
        return units
    }

    /**
     * Takes in every entry the file holds that this instance does not, and refreshes the ones the file
     * has a newer copy of. Used when a move names a key this instance never saw: the file is the record,
     * and an instance that has not written since another one did is holding a stale list.
     */
    /**
     * The freshest copy of [key] this process can see: the file's, unless this instance holds a strictly
     * newer one. The file is the record, so an equal timestamp goes to the file. Two writers that stamp the
     * same millisecond - which the send path does, its writes are microseconds apart - must not let a stale
     * in-memory entry win a tie and move a checkpoint backwards.
     */
    /**
     * 34.2: the entry for [key] as the whole process knows it, memory and file together.
     *
     * Every repository instance keeps its own map over the one file (see the companion comment), and the
     * send and the printer's answers do not always come through the same instance: the live-status
     * service writes ACCEPTED, PRINTING and COMPLETED. A reader that asked only its own map answered
     * "no journal entry" for a job the file plainly held, which is how the confirmation card sat on
     * "The job was sent" through the whole run while the file said PRINTING and then COMPLETED (gate run
     * 48296252438). This is the same comparison the mutators already use: the newer copy wins, and the
     * file wins a tie, because the writer that moved the stage on is the one holding it.
     */
    fun newest(key: String): JobCheckpoint? = synchronized(lock) { freshest(key) }

    private fun freshest(key: String): JobCheckpoint? {
        val here = items[key]
        val disk = runCatching { store.load() }.getOrDefault(emptyList()).lastOrNull { it.idempotencyKey == key }
        return when {
            disk == null -> here
            here == null -> disk
            disk.updatedAtMs >= here.updatedAtMs -> disk
            else -> here
        }
    }

    /**
     * Writes the file: the file is the base, and only the keys THIS operation wrote are laid over it.
     *
     * Read-merge-write with "newest timestamp wins" is not enough on its own. Two writers stamping the same
     * millisecond make the loser's copy look neither newer nor older, so a stale entry quietly rewrote a
     * stage the other writer had already moved on - the interleaving test read KEY-B-1 back as SENDING after
     * it had reached PRINTING, and the same tie exists on a device where the whole send happens inside one
     * millisecond. So the rule is structural, not temporal: the file is loaded first and [touched] are the
     * only entries that may differ from it. A writer therefore cannot drop or regress an entry it did not
     * write, in any interleaving, and the merge is safe by construction.
     */
    private fun persist(touched: Collection<String>) {
        val mine = touched.associateWith { items[it] }
        items.clear()
        runCatching { store.load() }.getOrDefault(emptyList()).forEach { items[it.idempotencyKey] = it }
        mine.forEach { (k, v) -> if (v != null) items[k] = v }
        val now = clock()
        removableUnits().filter { now - it.first >= retentionMs }
            .forEach { unit -> unit.second.forEach { items.remove(it) } }
        while (items.size > maxEntries) {
            val oldestUnit = removableUnits().minByOrNull { it.first }
            if (oldestUnit != null) {
                oldestUnit.second.forEach { items.remove(it) }
                continue
            }
            val oldest = items.values.minByOrNull { it.updatedAtMs } ?: break
            items.remove(oldest.idempotencyKey)
        }
        store.save(items.values.toList())
    }
}
