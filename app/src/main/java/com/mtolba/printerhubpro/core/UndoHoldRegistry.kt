package com.mtolba.printerhubpro.core

import android.content.Context
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import com.mtolba.printerhubpro.printing.JobCheckpoint
import org.json.JSONObject

/**
 * Phase 62a: undo window. A print can be held in the APP for a short, visible time before it
 * is dispatched to the printer. Undo exists ONLY while the state is HELD.
 *
 * Hard boundary: the single compare-and-set HELD -> DISPATCHING. Whoever wins it decides:
 * undo wins = nothing is ever sent; the timer wins = the job is dispatched and undo is refused
 * (ALREADY_DISPATCHED). After that point only the printer/cancelJob can stop it, and only
 * if the protocol supports it.
 *
 * Process death: holds live in memory and in a small prefs record. If the process dies while a
 * job is HELD, the job is DROPPED (never sent later). On next start takeDropped() returns
 * those records exactly once so the UI can tell the user "this was NOT printed".
 */
object UndoHoldRegistry {
    enum class State { HELD, DISPATCHING, DISPATCHED, CANCELLED, FAILED }

    /**
     * FAILED_AFTER_DISPATCH, not FAILED_BEFORE_DISPATCH: state FAILED is only reachable from
     * DISPATCHING, so a dispatch was attempted and the job may have printed. Saying "before dispatch"
     * would tell the user nothing was sent when something may have been.
     */
    enum class UndoOutcome { CANCELLED, ALREADY_DISPATCHED, FAILED_AFTER_DISPATCH, UNKNOWN_HOLD }

    class Entry(
        val holdId: String,
        val label: String,
        val printerName: String,
        val startedElapsed: Long,
        val delayMs: Long,
        val onCancel: () -> Unit
    ) {
        val state = AtomicReference(State.HELD)

        /** HELD or DISPATCHING: a hold whose dispatch may still run, so it is never replaced. */
        fun isLive(): Boolean {
            val current = state.get()
            return current == State.HELD || current == State.DISPATCHING
        }
        @Volatile var failureCode: String = ""
        /** The key resolveInterruptedSend needs, when the failure was an interrupted send. */
        @Volatile var failureKey: String = ""
        /** 38.21: the sentence to show beside [failureCode]; never a key, so it may be rendered. */
        @Volatile var failureMessage: String = ""

        /** 51.71: the same sentence in English, when the host had one. Empty means it had none. */
        @Volatile var failureMessageEn: String = ""
        @Volatile var finishedElapsed: Long = 0L
        /** True once the UI has read this hold's failure, so it is not pruned before it is seen. */
        @Volatile var acknowledged: Boolean = false

        /**
         * 34.2: the journal key of the job this hold dispatched, recorded by the dispatch itself, so the
         * card can keep following the printer's own answers after the hold is over. Blank until the send
         * has begun: a hold that was undone never sent anything and never gets a key.
         */
        @Volatile var submissionKey: String = ""
    }

    private const val PREFS = "undo_holds"
    private const val KEY = "held"
    private val entries = ConcurrentHashMap<String, Entry>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun hold(
        context: Context,
        holdId: String,
        label: String,
        printerName: String,
        delayMs: Long,
        onCancel: () -> Unit,
        dispatch: suspend () -> UndoDispatchResult,
        /** Called off the main thread when a dispatch fails, so a paused UI is told instead of polling. */
        onFailed: ((holdId: String, failureCode: String) -> Unit)? = null
    ): Entry {
        val app = context.applicationContext
        pruneFinished()
        // A duplicate holdId must not overwrite a live entry: the first dispatch would be orphaned and
        // could still be running while a second one started. The check and the insert are one atomic
        // step (claim): a read followed by a write lets two concurrent calls both pass the check.
        val (entry, created) = claim(holdId) {
            Entry(holdId, label, printerName, SystemClock.elapsedRealtime(), delayMs, onCancel)
        }
        if (!created) return entry
        persistAdd(app, entry)
        scope.launch {
            delay(delayMs)
            if (entry.state.compareAndSet(State.HELD, State.DISPATCHING)) {
                // Removed BEFORE dispatch: a crash during dispatch must not be reported as "dropped, not printed".
                persistRemove(app, holdId)
                try {
                    applyFinish(entry, finishOf(dispatch()))
                } catch (t: Throwable) {
                    // The lambda classifies; a throw that escapes it still has to end honestly.
                    android.util.Log.w("UndoHold", "dispatch failed: ${t.javaClass.simpleName}")
                    applyFinish(entry, finishForThrowable())
                } finally {
                    entry.finishedElapsed = SystemClock.elapsedRealtime()
                    if (entry.state.get() == State.FAILED) {
                        runCatching { onFailed?.invoke(holdId, entry.failureCode) }
                    }
                }
            }
        }
        return entry
    }

    /**
     * The one atomic check-and-put for [holdId]. Returns the entry that owns the id afterwards and
     * whether this call created it. A live hold (HELD or DISPATCHING) is never replaced: the losing
     * caller gets that entry back and starts no dispatch, so one id can never orphan a running send.
     * ConcurrentHashMap.compute holds the bin lock across the whole check-and-put; a read followed by
     * a write does not, which is how a second hold used to replace a live one.
     */
    internal fun claim(holdId: String, factory: () -> Entry): Pair<Entry, Boolean> {
        var created = false
        val entry = entries.compute(holdId) { _, existing ->
            if (existing != null && existing.isLive()) {
                existing
            } else {
                created = true
                factory()
            }
        }!!
        return entry to created
    }

    fun undo(context: Context, holdId: String): UndoOutcome {
        val entry = entries[holdId] ?: return UndoOutcome.UNKNOWN_HOLD
        if (entry.state.compareAndSet(State.HELD, State.CANCELLED)) {
            persistRemove(context.applicationContext, holdId)
            entry.finishedElapsed = SystemClock.elapsedRealtime()
            runCatching { entry.onCancel() }
            return UndoOutcome.CANCELLED
        }
        return when (entry.state.get()) {
            State.CANCELLED -> UndoOutcome.CANCELLED // idempotent second tap
            State.FAILED -> UndoOutcome.FAILED_AFTER_DISPATCH
            else -> UndoOutcome.ALREADY_DISPATCHED
        }
    }

    private fun applyFinish(entry: Entry, finish: UndoFinish) {
        entry.failureCode = finish.failureCode
        entry.failureKey = finish.failureKey
        entry.failureMessage = finish.failureMessage
        entry.failureMessageEn = finish.failureMessageEn
        entry.state.set(if (finish.state == "DISPATCHED") State.DISPATCHED else State.FAILED)
    }

    /** Snapshot for the countdown. remainingMs is 0 once the boundary has passed. */
    /**
     * 34.2: the hold's state, plus - once the job has been dispatched - the journal's own stage for it,
     * read through [journalLookup]. The card the send leaves the user on follows these fields, so a job
     * that is printing or confirmed by the printer says so where the person is looking. Absent means the
     * host has no journal entry: the card then keeps the hold's own wording and invents no state.
     */
    fun state(holdId: String, journalLookup: ((String) -> JobCheckpoint?)? = null): Map<String, Any?> {
        val e = entries[holdId]
            ?: return UndoHoldStateView.of("UNKNOWN_HOLD", "", "", null, "", "")
        val st = e.state.get()
        val remaining = if (st == State.HELD) {
            (e.delayMs - (SystemClock.elapsedRealtime() - e.startedElapsed)).coerceAtLeast(0L)
        } else 0L
        // Reading the state is how the UI learns about a failure, so a read acknowledges it.
        if (st == State.FAILED) e.acknowledged = true
        val base = UndoHoldStateView.of(
            st.name, e.failureCode, e.failureKey, remaining, e.label, e.printerName, e.failureMessage,
            e.failureMessageEn
        )
        val key = e.submissionKey
        if (key.isBlank() || journalLookup == null) {
            logFollowOnce(holdId, "no journal key recorded for hold $holdId (state=${st.name})")
            return base
        }
        val cp = journalLookup(key)
        if (cp == null) {
            logFollowOnce(holdId, "the journal has no entry for key $key (hold $holdId, state=${st.name})")
            return base
        }
        return base + mapOf(
            "journalStage" to cp.stage.name,
            "journalDetail" to cp.detail,
            // The printer's own handle for the job, so the card can name the job the printer answered about.
            "journalAcceptedAs" to (
                cp.acceptanceReplies.lastOrNull { it.printerJobId.isNotBlank() }?.printerJobId ?: ""
            )
        )
    }

    /** Holds already reported as unable to follow the journal, so a 2s poll does not write 30 lines. */
    private val followLogged = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun logFollowOnce(holdId: String, line: String) {
        if (followLogged.add(holdId)) android.util.Log.w("UndoHold", line)
    }

    /** Records the journal key of the job a hold dispatched. Called by the dispatch itself, never guessed. */
    fun recordSubmissionKey(holdId: String, submissionKey: String) {
        if (submissionKey.isBlank()) return
        entries[holdId]?.submissionKey = submissionKey
    }

    /** Holds that were still HELD when the previous process died. Returned once, then cleared. */
    @Synchronized
    fun takeDropped(context: Context): List<Map<String, Any?>> {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        val live = entries.keys
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val dropped = mutableListOf<Map<String, Any?>>()
        val keep = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("holdId") in live) { keep.put(o); continue } // still held in THIS process
            dropped += mapOf(
                "holdId" to o.optString("holdId"),
                "label" to o.optString("label"),
                "printerName" to o.optString("printerName"),
                "printed" to false
            )
        }
        prefs.edit().putString(KEY, keep.toString()).apply()
        return dropped
    }

    private fun pruneFinished() {
        val now = SystemClock.elapsedRealtime()
        // A failure carrying a key means an interrupted send the user still has to answer: keep it
        // until the UI has read it, however long that takes.
        entries.entries.removeIf { (_, e) ->
            val stale = e.finishedElapsed != 0L && now - e.finishedElapsed > 10 * 60_000L
            stale && !(e.failureKey.isNotEmpty() && !e.acknowledged)
        }
    }

    @Synchronized private fun persistAdd(app: Context, e: Entry) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrDefault(JSONArray())
        arr.put(JSONObject().put("holdId", e.holdId).put("label", e.label).put("printerName", e.printerName))
        prefs.edit().putString(KEY, arr.toString()).commit()
    }

    @Synchronized private fun persistRemove(app: Context, holdId: String) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrDefault(JSONArray())
        val keep = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("holdId") != holdId) keep.put(o)
        }
        prefs.edit().putString(KEY, keep.toString()).commit()
    }
}
