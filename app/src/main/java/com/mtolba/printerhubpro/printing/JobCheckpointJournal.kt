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

data class JobCheckpoint(
    val idempotencyKey: String,
    val printerId: String,
    val stage: CheckpointStage,
    val attempt: Int,
    val updatedAtMs: Long,
    val detail: String = ""
)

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
                            o.optInt("attempt", 1), o.optLong("updatedAtMs"), o.optString("detail")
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

    fun get(key: String): JobCheckpoint? = synchronized(lock) { items[key] }
    fun pendingUserDecisions(): List<JobCheckpoint> = synchronized(lock) {
        items.values.filter { it.stage == CheckpointStage.INTERRUPTED_UNCERTAIN }
    }
    fun resumable(): List<JobCheckpoint> = synchronized(lock) {
        items.values.filter { it.stage == CheckpointStage.PREPARED }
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
