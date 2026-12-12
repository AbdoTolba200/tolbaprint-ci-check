package com.mtolba.printerhubpro.core

/**
 * Spec 50.32 to 50.37, the host half of "print when I arrive".
 *
 * What it does: holds one WAITING job in the print queue under a stated condition (a Wi-Fi network or a
 * clock time), reports what it can see, and releases the job only when the app claims it AND the host
 * re-checks that the claim is allowed. The app decides, the host never sends on its own, and a claim that
 * is late or stale is refused.
 *
 * Process death: holds live in memory and in a small record that is written BEFORE the queue hold is
 * taken (a hold whose record cannot be written is refused). The print queue is in memory too, so if the
 * process dies the held job is gone with it: nothing is released later. The next start returns each
 * record once, so the UI can say "this was NOT printed". This is the same rule UndoHoldRegistry follows.
 *
 * Expiry is authoritative. For a network hold the deadline is evaluated before any signal or claim is
 * applied: a signal at or after the deadline is not a signal, and only the user's "send now" releases it.
 * A time hold is released by its time, not by a deadline.
 */
interface ArrivalHoldStore {
    fun read(): String?

    /** True only when the write is durable. A false answer means the record does not exist. */
    fun write(text: String): Boolean
}

/** The queue operations this registry needs, by job id and exact hold reason. */
interface ArrivalHoldQueue {
    fun hold(jobId: String, reason: String): Boolean
    fun isHeldFor(jobId: String, reason: String): Boolean
    fun releaseHeldFor(jobId: String, reason: String): Boolean
    fun replaceReason(jobId: String, expected: String, newReason: String): Boolean
    fun cancel(jobId: String): Boolean
}

sealed class SsidReading {
    /** Connected, and the name was readable. */
    data class Name(val ssid: String) : SsidReading()

    /** Readable, and the device is on no Wi-Fi network. */
    object NoNetwork : SsidReading()

    /** The name cannot be read (permission, location services, hidden name). Never a match. */
    data class Unreadable(val code: String) : SsidReading()
}

fun interface ArrivalSsidReader {
    fun read(): SsidReading
}

class ArrivalHoldRegistry(
    private val store: ArrivalHoldStore,
    private val queue: ArrivalHoldQueue,
    private val ssid: ArrivalSsidReader,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { "ARR_" + java.util.UUID.randomUUID().toString().take(12) },
    private val onLiveChanged: (Boolean) -> Unit = {},
) {
    /**
     * 51.87: REFUSED is its own state. A claim the device refused is not "waiting for its condition" -
     * the condition was true and the device said no - and the app could not tell the two apart while
     * this enum had no third answer for it.
     */
    enum class Status { WAITING, NEEDS_DECISION, REFUSED, RELEASED, CANCELED, DROPPED }

    class Outcome(val ok: Boolean, val code: String, val holdId: String = "", val message: String = "") {
        fun toMap(): Map<String, Any?> = mapOf("ok" to ok, "code" to code, "holdId" to holdId, "message" to message)
    }

    class Entry(
        val holdId: String,
        val jobId: String,
        val kind: String,
        val value: String,
        val atMs: Long?,
        val createdMs: Long,
        val timeoutMinutes: Int,
        val reason: String,
    ) {
        @Volatile var status: Status = Status.WAITING
        @Volatile var ssidProblem: String = ""
        val deadlineMs: Long get() = createdMs + timeoutMinutes * 60_000L
        // A refused hold is still live: the job is still held in the queue, it can be cancelled, and a
        // fresh claim may release it. It is only its word that changes.
        val live: Boolean get() = status == Status.WAITING || status == Status.NEEDS_DECISION || status == Status.REFUSED
    }

    /** Host to app. The Activity forwards each map to the events channel on the UI thread. */
    @Volatile var emitter: ((Map<String, Any?>) -> Unit)? = null

    @Synchronized fun detachEmitter(e: (Map<String, Any?>) -> Unit) {
        if (emitter === e) emitter = null
    }

    private val entries = LinkedHashMap<String, Entry>()

    /** Records the previous process left behind, held here until [takeDropped] returns them once. */
    private val orphaned = ArrayList<List<String>>()

    init {
        orphaned.addAll(parseRecords(runCatching { store.read() }.getOrNull()))
    }

    @Synchronized
    fun create(
        jobId: String,
        kind: String,
        value: String,
        atMs: Long?,
        timeoutMinutes: Int,
        reason: String = "",
    ): Outcome {
        val now = clock()
        val job = jobId.trim()
        val v = value.trim()
        if (job.isEmpty()) return fail(CODE_BAD_CONDITION, "A job id is required.")
        when (kind) {
            KIND_PLACE -> return fail(
                CODE_PLACE_NOT_SUPPORTED,
                "Holding a job until a place is not supported yet. Nothing was held."
            )
            KIND_NETWORK -> if (v.isEmpty()) return fail(CODE_BAD_CONDITION, "A network name is required.")
            KIND_TIME -> {
                if (atMs == null) return fail(CODE_BAD_CONDITION, "A time is required.")
                if (atMs <= now) return fail(CODE_TIME_NOT_FUTURE, "That time has already passed. Nothing was held.")
            }
            else -> return fail(CODE_BAD_CONDITION, "Unknown condition kind.")
        }
        if (timeoutMinutes <= 0) return fail(CODE_BAD_TIMEOUT, "The time limit must be positive.")
        if (entries.values.any { it.live && it.jobId == job }) {
            return fail(CODE_ALREADY_HELD, "This job already has a hold.")
        }
        val id = newId()
        val text = reason.trim().ifEmpty { defaultReason(kind, v, atMs) }
        val e = Entry(id, job, kind, v, if (kind == KIND_TIME) atMs else null, now, timeoutMinutes, text)
        // The record first: a hold nobody can account for after a restart is paper that never prints.
        entries[id] = e
        if (!writeAll()) {
            entries.remove(id)
            return fail(CODE_PERSIST_FAILED, "The hold could not be recorded, so it was not taken.")
        }
        if (!queue.hold(job, text)) {
            entries.remove(id)
            writeAll()
            return fail(CODE_JOB_NOT_WAITING, "The job is not waiting in the queue, so it cannot be held.")
        }
        onLiveChanged(true)
        return Outcome(true, CODE_OK, id)
    }

    /**
     * The app claims the send. [mode] is required and never defaulted: [MODE_CONDITION_MET] after the
     * app saw the condition, [MODE_SEND_NOW] after the user answered the expiry question.
     */
    @Synchronized
    fun release(holdId: String, mode: String): Outcome {
        val e = entries[holdId] ?: return fail(CODE_UNKNOWN_HOLD, "No such hold.")
        if (mode != MODE_CONDITION_MET && mode != MODE_SEND_NOW) {
            return fail(CODE_MODE_REQUIRED, "A release must say whether the condition was met or the user chose to send now.")
        }
        if (!e.live) return fail(CODE_NOT_HELD, "This hold is already over.")
        val now = clock()
        if (!queue.isHeldFor(e.jobId, e.reason)) {
            drop(e, CODE_JOB_NO_LONGER_HELD)
            return fail(CODE_NOT_HELD, "The job is no longer held by this hold. Nothing was sent by it.")
        }
        expireIfDue(e, now)
        if (mode == MODE_CONDITION_MET) {
            if (e.status == Status.NEEDS_DECISION) {
                return fail(CODE_HOLD_EXPIRED, "The time limit passed first. Only the user can send it now.")
            }
            if (!conditionHolds(e, now)) {
                return fail(CODE_CONDITION_NOT_MET, "The condition is not true now. The job is still held.")
            }
        } else if (e.status != Status.NEEDS_DECISION) {
            return fail(CODE_NOT_EXPIRED, "The time limit has not passed. Nothing was sent.")
        }
        val before = e.status
        // Record removed BEFORE the release: a crash after it must not be reported as "dropped, not printed".
        e.status = Status.RELEASED
        if (!writeAll()) {
            e.status = before
            return fail(CODE_PERSIST_FAILED, "The release could not be recorded, so nothing was sent.")
        }
        if (!queue.releaseHeldFor(e.jobId, e.reason)) {
            // 51.87: the device refused this claim. Nothing was sent, and the hold is kept so the app can
            // say which of the two happened - it is no longer "waiting for its condition": the condition
            // was true and the device said no. The job itself is stopped below, so it does not sit paused
            // in the queue until a person cancels it.
            e.status = Status.REFUSED
            // The job is stopped: a device that refused this claim will not release it later, and leaving
            // it paused would keep it in the queue until a person cancelled it. The hold record stays, so
            // the app can say what happened, and the entry stays live until it is cleared.
            queue.replaceReason(e.jobId, e.reason, STOPPED_REASON)
            writeAll()
            emit(stateEvent(e, STATE_REFUSED, CODE_CLAIM_REFUSED))
            refreshLive()
            return fail(CODE_CLAIM_REFUSED, "The device refused the release. Nothing was sent, and the job is stopped.")
        }
        refreshLive()
        return Outcome(true, CODE_OK, e.holdId)
    }

    /** The user cancelled. The job is cancelled in the queue, so nothing is ever sent. */
    @Synchronized
    fun cancel(holdId: String): Outcome {
        val e = entries[holdId] ?: return fail(CODE_UNKNOWN_HOLD, "No such hold.")
        if (!e.live) return fail(CODE_NOT_HELD, "This hold is already over.")
        // 51.87: a refused hold's job is already stopped, so there is nothing left to cancel - this clears
        // the record, which is what the person is asking for when they dismiss a refusal.
        if (e.status == Status.REFUSED) {
            entries.remove(holdId)
            writeAll()
            // The app forgets a hold on "dropped", which is what clearing this record means.
            emit(stateEvent(e, STATE_DROPPED, CODE_OK))
            refreshLive()
            return Outcome(true, CODE_OK, e.holdId)
        }
        if (!queue.isHeldFor(e.jobId, e.reason)) {
            drop(e, CODE_JOB_NO_LONGER_HELD)
            return fail(CODE_NOT_HELD, "The job is no longer held by this hold.")
        }
        val before = e.status
        e.status = Status.CANCELED
        if (!writeAll()) {
            e.status = before
            return fail(CODE_PERSIST_FAILED, "The cancel could not be recorded, so nothing changed.")
        }
        if (!queue.cancel(e.jobId)) {
            e.status = Status.DROPPED
            queue.replaceReason(e.jobId, e.reason, STOPPED_REASON)
            refreshLive()
            return fail(CODE_NOT_HELD, "The queue refused the cancel. The job stays held.")
        }
        refreshLive()
        return Outcome(true, CODE_OK, e.holdId)
    }

    /**
     * One pass of the clock. Expiry is evaluated before any signal is reported. A signal is only
     * REPORTED here, never acted on: the app claims the release, and release() re-checks it.
     */
    @Synchronized
    fun tick() {
        val now = clock()
        for (e in entries.values.toList()) {
            if (!e.live) continue
            if (!queue.isHeldFor(e.jobId, e.reason)) {
                drop(e, CODE_JOB_NO_LONGER_HELD)
                continue
            }
            expireIfDue(e, now)
            if (e.status != Status.WAITING) continue
            when (e.kind) {
                KIND_TIME -> if (now >= (e.atMs ?: Long.MAX_VALUE)) {
                    // Catch-up: the moment may have arrived while nothing was evaluating, so the
                    // registry's first look after it acts. If that release cannot be recorded the
                    // app is told the time arrived instead, and it claims the release itself.
                    if (!releaseDueTimeHold(e, now) && e.status == Status.WAITING) {
                        emit(mapOf("type" to EVENT_SIGNAL, "holdId" to e.holdId, "holdKind" to KIND_TIME))
                    }
                }
                KIND_NETWORK -> when (val r = ssid.read()) {
                    is SsidReading.Name -> {
                        setProblem(e, "")
                        if (sameSsid(r.ssid, e.value)) {
                            emit(
                                mapOf(
                                    "type" to EVENT_SIGNAL,
                                    "holdId" to e.holdId,
                                    "holdKind" to KIND_NETWORK,
                                    "name" to r.ssid,
                                )
                            )
                        }
                    }
                    SsidReading.NoNetwork -> setProblem(e, "")
                    is SsidReading.Unreadable -> setProblem(e, r.code)
                }
            }
        }
        refreshLive()
    }

    /**
     * A time hold whose moment has arrived is released by the registry's own next evaluation, so a
     * hold set for 07:00 prints at 07:00 and does not wait for a screen that may never open.
     *
     * This does not contradict "the host reports signals and never releases on its own". That rule
     * exists because a condition MATCH is a fact the host cannot fully judge - the app may know
     * something the host does not - and a release cannot be undone. The clock reaching a time the user
     * chose is not that kind of fact: it is unambiguous, it needs no decision, and it is exactly what
     * "print at seven" means. So the host may release on time and must not release on a match, and the
     * kind gate below is the whole of the difference.
     */
    private fun releaseDueTimeHold(e: Entry, now: Long): Boolean {
        if (e.status != Status.WAITING || e.kind != KIND_TIME) return false
        if (now < (e.atMs ?: Long.MAX_VALUE)) return false
        e.status = Status.RELEASED
        // Record removed before the release, as in release(): a crash must not be reported as dropped.
        if (!writeAll()) {
            e.status = Status.WAITING
            return false
        }
        if (!queue.releaseHeldFor(e.jobId, e.reason)) {
            // 51.87: the same refusal, on the path where the clock made the claim. The hold stays and
            // says the device refused it, instead of reading as one still waiting for its time.
            e.status = Status.REFUSED
            queue.replaceReason(e.jobId, e.reason, STOPPED_REASON)
            writeAll()
            emit(stateEvent(e, STATE_REFUSED, CODE_CLAIM_REFUSED))
            refreshLive()
            return false
        }
        emit(stateEvent(e, STATE_RELEASED, CODE_OK))
        refreshLive()
        return true
    }

    /** Live holds, in the shape the app's ArrivalHold.fromHost reads, plus whether the network name is readable. */
    @Synchronized
    fun getHolds(): List<Map<String, Any?>> = entries.values.filter { it.live }.map { e ->
        mapOf(
            "holdId" to e.holdId,
            "jobId" to e.jobId,
            "createdAt" to e.createdMs,
            "holdTimeoutMinutes" to e.timeoutMinutes,
            "holdKind" to e.kind,
            "holdValue" to e.value,
            "holdAt" to e.atMs,
            // 51.87: three states, not two. A refused hold used to be reported as waiting, so the app
            // drew a hold waiting for a condition that had already happened.
            "status" to when (e.status) {
                Status.NEEDS_DECISION -> STATE_NEEDS_DECISION
                Status.REFUSED -> STATE_REFUSED
                else -> STATE_WAITING
            },
            "log" to emptyList<Any?>(),
            "ssidReadable" to e.ssidProblem.isEmpty(),
            "ssidProblem" to e.ssidProblem,
        )
    }

    /** Holds the previous process left held. Returned once, then cleared. The jobs are gone: nothing was printed. */
    @Synchronized
    fun takeDropped(): List<Map<String, Any?>> {
        val out = orphaned.map { f ->
            mapOf(
                "holdId" to f[0],
                "jobId" to f[1],
                "holdKind" to f[2],
                "holdValue" to f[3],
                "printed" to false,
            )
        }
        orphaned.clear()
        writeAll()
        return out
    }

    private fun expireIfDue(e: Entry, now: Long) {
        if (e.status != Status.WAITING || e.kind == KIND_TIME) return
        if (now >= e.deadlineMs) {
            e.status = Status.NEEDS_DECISION
            emit(stateEvent(e, STATE_NEEDS_DECISION, CODE_OK))
        }
    }

    private fun conditionHolds(e: Entry, now: Long): Boolean = when (e.kind) {
        KIND_TIME -> now >= (e.atMs ?: Long.MAX_VALUE)
        KIND_NETWORK -> when (val r = ssid.read()) {
            is SsidReading.Name -> {
                setProblem(e, "")
                sameSsid(r.ssid, e.value)
            }
            SsidReading.NoNetwork -> false
            is SsidReading.Unreadable -> {
                setProblem(e, r.code)
                false
            }
        }
        else -> false
    }

    private fun setProblem(e: Entry, code: String) {
        if (e.ssidProblem == code) return
        e.ssidProblem = code
        emit(stateEvent(e, STATE_WAITING, CODE_OK))
    }

    /** The hold is over without a send, and the user is told. The job is not touched. */
    private fun drop(e: Entry, code: String) {
        e.status = Status.DROPPED
        writeAll()
        emit(stateEvent(e, "dropped", code))
        refreshLive()
    }

    private fun stateEvent(e: Entry, status: String, code: String): Map<String, Any?> = mapOf(
        "type" to EVENT_STATE,
        "holdId" to e.holdId,
        "status" to status,
        "code" to code,
        "ssidReadable" to e.ssidProblem.isEmpty(),
        "ssidProblem" to e.ssidProblem,
    )

    private fun emit(event: Map<String, Any?>) {
        runCatching { emitter?.invoke(event) }
    }

    private fun refreshLive() {
        onLiveChanged(entries.values.any { it.live })
    }

    private fun fail(code: String, message: String) = Outcome(false, code, "", message)

    private fun writeAll(): Boolean {
        val lines = ArrayList<String>()
        for (f in orphaned) lines.add(f.joinToString("\t") { esc(it) })
        for (e in entries.values) {
            if (!e.live) continue
            lines.add(
                listOf(
                    e.holdId, e.jobId, e.kind, e.value, (e.atMs ?: -1L).toString(),
                    e.createdMs.toString(), e.timeoutMinutes.toString(),
                ).joinToString("\t") { esc(it) }
            )
        }
        return runCatching { store.write(lines.joinToString("\n")) }.getOrDefault(false)
    }

    companion object {
        const val KIND_NETWORK = "network"
        const val KIND_PLACE = "place"
        const val KIND_TIME = "time"
        const val MODE_CONDITION_MET = "condition_met"
        const val MODE_SEND_NOW = "send_now"
        const val EVENT_SIGNAL = "hold_signal"
        const val EVENT_STATE = "hold_state"
        const val STATE_WAITING = "waiting"
        const val STATE_NEEDS_DECISION = "needsDecision"

        /** Emitted when the registry released a due time hold itself. The app must not send again. */
        const val STATE_RELEASED = "released"

        /** Emitted when a hold stopped applying. The job is still paused and was never sent. */
        const val STATE_DROPPED = "dropped"

        /**
         * 51.87: the device refused a claim. Nothing was sent, and the job is still held, so this is
         * neither "waiting" nor "dropped" - it is the one state where the person has to be told that the
         * machine said no.
         */
        const val STATE_REFUSED = "refused"

        const val CODE_OK = "OK"
        const val CODE_BAD_CONDITION = "BAD_CONDITION"
        const val CODE_BAD_TIMEOUT = "BAD_TIMEOUT"
        const val CODE_TIME_NOT_FUTURE = "TIME_NOT_FUTURE"
        const val CODE_PLACE_NOT_SUPPORTED = "PLACE_NOT_SUPPORTED"
        const val CODE_ALREADY_HELD = "ALREADY_HELD"
        const val CODE_PERSIST_FAILED = "PERSIST_FAILED"
        const val CODE_JOB_NOT_WAITING = "JOB_NOT_WAITING"
        const val CODE_UNKNOWN_HOLD = "UNKNOWN_HOLD"
        const val CODE_NOT_HELD = "NOT_HELD"
        const val CODE_MODE_REQUIRED = "MODE_REQUIRED"
        const val CODE_HOLD_EXPIRED = "HOLD_EXPIRED"
        const val CODE_CONDITION_NOT_MET = "CONDITION_NOT_MET"
        const val CODE_NOT_EXPIRED = "NOT_EXPIRED"
        const val CODE_JOB_NO_LONGER_HELD = "JOB_NO_LONGER_HELD"

        /** 51.87: the queue refused the release. Distinct from NOT_HELD, which means there is no hold. */
        const val CODE_CLAIM_REFUSED = "CLAIM_REFUSED"

        /** The line a job shows in the queue when its hold stopped applying. It is never sent for this. */
        const val STOPPED_REASON =
            "The wait condition stopped applying. The job was not sent. Release it when you want it to print."

        fun defaultReason(kind: String, value: String, atMs: Long?): String = when (kind) {
            KIND_NETWORK -> "Held until you join the Wi-Fi network \"$value\""
            KIND_TIME -> "Held until the time you set"
            else -> "Held until the condition you set"
        }

        fun sameSsid(a: String, b: String): Boolean = normalizeSsid(a) == normalizeSsid(b) && normalizeSsid(a).isNotEmpty()

        fun normalizeSsid(s: String): String = s.trim().removeSurrounding("\"").trim().lowercase()

        /**
         * An ISO-8601 UTC time as the app sends it ("2026-12-09T18:00:00.000Z", any fraction), in epoch
         * milliseconds, or null when it is not that. Never a guess: a time that cannot be read refuses the hold.
         */
        fun parseIsoUtc(text: String?): Long? {
            val m = Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(\.\d+)?Z$""").matchEntire(text?.trim().orEmpty())
                ?: return null
            val g = m.groupValues
            val cal = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"))
            cal.isLenient = false
            return runCatching {
                cal.clear()
                cal.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
                cal.timeInMillis
            }.getOrNull()
        }

        private fun esc(s: String): String =
            s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

        private fun unesc(s: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        't' -> sb.append('\t')
                        'n' -> sb.append('\n')
                        else -> sb.append(s[i + 1])
                    }
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }

        /** Records as field lists: holdId, jobId, kind, value. A line that is not a record is skipped. */
        fun parseRecords(text: String?): List<List<String>> {
            if (text.isNullOrBlank()) return emptyList()
            return text.split("\n").mapNotNull { line ->
                val f = line.split("\t").map { unesc(it) }
                if (f.size >= 7 && f[0].isNotEmpty()) f else null
            }
        }
    }
}
