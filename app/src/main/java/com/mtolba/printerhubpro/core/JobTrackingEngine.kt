package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.printing.PrintJobCanceledSignal
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory job lifecycle tracker.
 *
 * State model (extends, never renames — Flutter consumes the JobStatus vocabulary
 * 'queued','submitted','processing','printing','completed','failed','cancelled'):
 *
 *  | lifecycle (JobStatus / DB value) | Flutter key | meaning & evidence rule              |
 *  |----------------------------------|-------------|--------------------------------------|
 *  | QUEUED                           | queued      | accepted locally, nothing sent yet   |
 *  | SPOOLING                         | processing  | preparing/rendering payload locally  |
 *  | SUBMITTED                        | submitted   | transport sending / accepted; NEVER  |
 *  |                                  |             | displayed as printed                |
 *  | PRINTING                         | printing    | only with evidence: direct printer   |
 *  |                                  |             | report (IPP) or ESTIMATED flag=true |
 *  | COMPLETED (status SUCCESS)       | completed   | only with evidence: IPP job-state,   |
 *  |                                  |             | documented purged⇒completed inference|
 *  | FAILED                           | failed      | confirmed failure                    |
 *  | CANCELED                         | cancelled   | cancel accepted locally / confirmed  |
 *  | UNKNOWN                          | unknown     | no physical-print evidence exists    |
 *
 * The FINE stage of a coarse JobStatus is carried in `statusSource` so the display
 * vocabulary stays untouched:
 *  CLIENT, TRANSPORT, TRANSPORT_SENDING, TRANSPORT_ACCEPTED, PRINTER_ACCEPTED,
 *  ESTIMATED, TRANSPORT_DELIVERED, PRINTER, PRINTER_INFERENCE, CANCEL_REQUESTED,
 *  USER, UNKNOWN.
 *
 * Also hosts the cancel-signal registry used by send loops: once [requestCancel]
 * is accepted for a traceId, every remaining copy/chunk push for that job throws
 * [PrintJobCanceledSignal] before the next write, so no further page data is
 * pushed after the cancel is accepted locally.
 */
object JobTrackingEngine {

    /** statusSource values (extend-only vocabulary, see class doc). */
    const val SOURCE_CLIENT = "CLIENT"
    const val SOURCE_TRANSPORT = "TRANSPORT"
    const val SOURCE_TRANSPORT_SENDING = "TRANSPORT_SENDING"
    const val SOURCE_TRANSPORT_ACCEPTED = "TRANSPORT_ACCEPTED"
    const val SOURCE_TRANSPORT_DELIVERED = "TRANSPORT_DELIVERED"
    const val SOURCE_PRINTER_ACCEPTED = "PRINTER_ACCEPTED"
    const val SOURCE_PRINTER = "PRINTER"
    const val SOURCE_PRINTER_INFERENCE = "PRINTER_INFERENCE"
    const val SOURCE_ESTIMATED = "ESTIMATED"
    const val SOURCE_CANCEL_REQUESTED = "CANCEL_REQUESTED"
    const val SOURCE_USER = "USER"
    const val SOURCE_UNKNOWN = "UNKNOWN"

    data class JobEvent(
        val traceId: String,
        val state: JobStatus,
        val progressPercent: Int,
        val truthfulEstimate: Boolean,
        val statusSource: String,
        val updatedAt: Long,
        val message: String,
        /** 11.2: structured error code, only ever set by a failure event. null for every other event. */
        val errorCode: String? = null,
        /**
         * The name of the line the screen words itself for [message], from [JobMessageKeys], or empty when this
         * event's sentence is the whole of what the row has to say. It travels with the sentence it keys: an event
         * that replaces the message without a key clears it, because a key that outlived its sentence would word a
         * line about something that did not happen.
         */
        val messageKey: String = "",
        /** The values [messageKey]'s sentence speaks, as JSON. Empty when there is no key. */
        val messageParams: String = ""
    )

    private val latestByTrace = ConcurrentHashMap<String, JobEvent>()

    // ---- 11.1 / 11.2: per-copy tracking (a transport fact, never proof of paper) ----

    /**
     * What is known about ONE copy of a job. HANDED_OFF means the transport finished pushing that
     * copy without an error. It is not a printed copy: nothing here is printer evidence.
     */
    enum class CopyState { PENDING, SENDING, HANDED_OFF, FAILED, UNCERTAIN }

    data class CopyProgress(val total: Int, val states: List<CopyState>) {
        val handedOff: Int get() = states.count { it == CopyState.HANDED_OFF }
    }

    private val copiesByTrace = ConcurrentHashMap<String, CopyProgress>()

    /** Sets copy [copyIndex] (1-based) of [total]. Returns null, recording nothing, for an impossible index. */
    fun markCopy(traceId: String, copyIndex: Int, total: Int, state: CopyState): CopyProgress? {
        if (traceId.isBlank() || total < 1 || copyIndex !in 1..total) return null
        return copiesByTrace.compute(traceId) { _, old ->
            val base = if (old != null && old.total == total) old.states else List(total) { CopyState.PENDING }
            CopyProgress(total, base.toMutableList().also { it[copyIndex - 1] = state })
        }
    }

    fun copyProgress(traceId: String): CopyProgress? = copiesByTrace[traceId]

    /**
     * Wraps the push of one copy: SENDING before, HANDED_OFF after a clean return, FAILED (or
     * UNCERTAIN when [isUncertain] says the data may have reached the printer) when it throws.
     * The exception is always rethrown unchanged.
     */
    inline fun <T> copyPush(
        traceId: String,
        copyIndex: Int,
        total: Int,
        isUncertain: (Throwable) -> Boolean = { false },
        block: () -> T
    ): T {
        markCopy(traceId, copyIndex, total, CopyState.SENDING)
        try {
            val result = block()
            markCopy(traceId, copyIndex, total, CopyState.HANDED_OFF)
            return result
        } catch (t: Throwable) {
            markCopy(traceId, copyIndex, total, if (isUncertain(t)) CopyState.UNCERTAIN else CopyState.FAILED)
            throw t
        }
    }

    // ---- Cancel registry (C: no further data after cancel accepted locally) ----

    private val cancelRequestedByTrace: MutableSet<String> =
        ConcurrentHashMap.newKeySet<String>()

    /**
     * 50.13: the flag a send in flight is watching, when it has one. Registered by the sender for the length of
     * its call and removed in its `finally`, so the map never holds a pointer after the send returns.
     */
    private val cancelFlags = ConcurrentHashMap<String, com.mtolba.printerhubpro.printing.CancelSignal>()

    /** Register the flag this trace's send is watching, so a cancel accepted now reaches the write loop. */
    fun attachCancelFlag(traceId: String, flag: com.mtolba.printerhubpro.printing.CancelSignal) {
        if (traceId.isNotBlank()) cancelFlags[traceId] = flag
    }

    /** Remove it. The flag itself is closed by its owner, not here. */
    fun detachCancelFlag(traceId: String) {
        if (traceId.isNotBlank()) cancelFlags.remove(traceId)
    }

    /** @return true when this call newly requested the cancel. */
    fun requestCancel(traceId: String): Boolean {
        if (traceId.isBlank()) return false
        val added = cancelRequestedByTrace.add(traceId)
        // 50.13: the send in flight is told at the same moment the flag is recorded, so a cancel accepted
        // between two socket writes stops the payload instead of waiting for the next copy to be checked.
        cancelFlags[traceId]?.cancel()
        return added
    }

    fun isCancelRequested(traceId: String): Boolean {
        if (traceId.isBlank()) return false
        return cancelRequestedByTrace.contains(traceId)
    }

    fun clearCancelRequest(traceId: String) {
        cancelRequestedByTrace.remove(traceId)
    }

    /**
     * Throws [PrintJobCanceledSignal] when a cancel was accepted for [traceId].
     * Send loops call this before EVERY copy/chunk push so no further page data
     * is written after the cancel was accepted locally.
     */
    fun throwIfCancelRequested(traceId: String, message: String = "Job cancel accepted — stopping before further data was sent.") {
        if (isCancelRequested(traceId)) {
            throw PrintJobCanceledSignal(message)
        }
    }

    // ---- Lifecycle marks ----

    fun markQueued(traceId: String, message: String = "Queued by user action"): JobEvent {
        return update(traceId, JobStatus.QUEUED, 0, truthfulEstimate = false, source = SOURCE_CLIENT, message = message)
    }

    /** Preparing: local payload preparation (client-side fact, no estimate needed). */
    fun markPreparing(traceId: String, progressPercent: Int = 5, message: String): JobEvent {
        return update(traceId, JobStatus.SPOOLING, progressPercent, truthfulEstimate = false, source = SOURCE_CLIENT, message = message)
    }

    /** Rendering: materializing filtered pages / layout (client-side fact). */
    fun markRendering(
        traceId: String,
        progressPercent: Int = 8,
        message: String,
        messageKey: String = "",
        messageParams: String = ""
    ): JobEvent {
        return update(
            traceId, JobStatus.SPOOLING, progressPercent, truthfulEstimate = false, source = SOURCE_CLIENT,
            message = message, messageKey = messageKey, messageParams = messageParams
        )
    }

    /** Transport sending — identical semantics to the legacy markSubmitted. */
    fun markSubmitted(traceId: String, message: String = "Submitted to transport"): JobEvent {
        return update(traceId, JobStatus.SUBMITTED, 5, truthfulEstimate = false, source = SOURCE_TRANSPORT_SENDING, message = message)
    }

    /**
     * Transport Accepted: the transport acknowledged the submission (IPP accepted,
     * LPD data acknowledged, socket written). NEVER maps to a "printed" display.
     */
    fun markTransportAccepted(traceId: String, progressPercent: Int, message: String): JobEvent {
        return update(traceId, JobStatus.SUBMITTED, progressPercent, truthfulEstimate = false, source = SOURCE_TRANSPORT_ACCEPTED, message = message)
    }

    /**
     * Printer Accepted (verifiable): IPP returned a job-id, so the printer itself
     * acknowledged the job. Still SUBMITTED — acceptance is not completion.
     */
    fun markPrinterAccepted(
        traceId: String,
        progressPercent: Int = 5,
        message: String,
        messageKey: String = "",
        messageParams: String = ""
    ): JobEvent {
        return update(
            traceId, JobStatus.SUBMITTED, progressPercent, truthfulEstimate = false,
            source = SOURCE_PRINTER_ACCEPTED, message = message,
            messageKey = messageKey, messageParams = messageParams
        )
    }

    fun markSpooling(traceId: String, progressPercent: Int, truthfulEstimate: Boolean, message: String): JobEvent {
        return update(
            traceId = traceId,
            state = JobStatus.SPOOLING,
            progressPercent = progressPercent,
            truthfulEstimate = truthfulEstimate,
            source = if (truthfulEstimate) SOURCE_ESTIMATED else SOURCE_TRANSPORT,
            message = message
        )
    }

    fun markPrinting(
        traceId: String,
        progressPercent: Int,
        truthfulEstimate: Boolean,
        message: String,
        messageKey: String = "",
        messageParams: String = ""
    ): JobEvent {
        return update(
            traceId = traceId,
            state = JobStatus.PRINTING,
            progressPercent = progressPercent,
            truthfulEstimate = truthfulEstimate,
            source = if (truthfulEstimate) SOURCE_ESTIMATED else SOURCE_PRINTER,
            message = message,
            messageKey = messageKey,
            messageParams = messageParams
        )
    }

    /** Time-based estimate that the job was handed to the transport (estimate=true). */
    fun markEstimatedSubmitted(traceId: String, message: String): JobEvent {
        return update(traceId, JobStatus.SUBMITTED, 5, truthfulEstimate = true, source = SOURCE_ESTIMATED, message = message)
    }

    /**
     * Transport delivered WITHOUT printer-side completion evidence (RAW/LPD/USB/BT,
     * or IPP accepted without a job-id). This stays UNKNOWN and non-terminal: it
     * must not enter completed counters, success history, or completion alerts.
     */
    fun markTransportDeliveredEstimate(
        traceId: String,
        message: String,
        messageKey: String = "",
        messageParams: String = ""
    ): JobEvent {
        return update(
            traceId, JobStatus.UNKNOWN, -1, truthfulEstimate = true, source = SOURCE_TRANSPORT_DELIVERED,
            message = message, messageKey = messageKey, messageParams = messageParams
        )
    }

    /** Completed ONLY with direct printer evidence (IPP job-state completed). */
    fun markCompleted(traceId: String, message: String): JobEvent {
        return update(traceId, JobStatus.COMPLETED, 100, truthfulEstimate = false, source = SOURCE_PRINTER, message = message)
    }

    /**
     * Purged⇒completed inference (CUPS-style): the printer no longer holds the job.
     * truthfulEstimate=true because it is an inference, not a direct report.
     */
    fun markCompletedByInference(
        traceId: String,
        progressPercent: Int = 100,
        message: String,
        messageKey: String = "",
        messageParams: String = ""
    ): JobEvent {
        return update(
            traceId, JobStatus.COMPLETED, progressPercent, truthfulEstimate = true,
            source = SOURCE_PRINTER_INFERENCE, message = message,
            messageKey = messageKey, messageParams = messageParams
        )
    }

    fun markFailed(traceId: String, message: String, errorCode: String? = null): JobEvent {
        return update(traceId, JobStatus.FAILED, -1, truthfulEstimate = false, source = SOURCE_PRINTER, message = message, errorCode = errorCode?.trim()?.takeIf { it.isNotEmpty() })
    }

    /** Result genuinely unknown (uncertain send outcome): stays non-terminal. */
    fun markStatusUnavailable(traceId: String, message: String): JobEvent {
        return update(traceId, JobStatus.UNKNOWN, -1, truthfulEstimate = true, source = SOURCE_UNKNOWN, message = message)
    }

    /** Cancel requested but data may still be in flight; transition to markCanceled follows. */
    fun markCancelRequested(traceId: String, message: String): JobEvent {
        return update(traceId, JobStatus.CANCELED, -1, truthfulEstimate = false, source = SOURCE_CANCEL_REQUESTED, message = message)
    }

    fun markCanceled(traceId: String, message: String): JobEvent {
        return update(traceId, JobStatus.CANCELED, -1, truthfulEstimate = false, source = SOURCE_USER, message = message)
    }

    fun snapshot(traceId: String): JobEvent? = latestByTrace[traceId]

    fun snapshotAll(): List<JobEvent> = latestByTrace.values.sortedByDescending { it.updatedAt }

    fun clearSnapshot(traceId: String) {
        latestByTrace.remove(traceId)
        copiesByTrace.remove(traceId)
    }

    fun apply(job: PrintJob, event: JobEvent): PrintJob {
        return job.copy(
            status = when (event.state) {
                JobStatus.COMPLETED -> JobStatus.SUCCESS.name
                else -> event.state.name
            },
            lifecycleState = event.state.name,
            progressPercent = event.progressPercent,
            truthfulEstimate = event.truthfulEstimate,
            statusSource = event.statusSource,
            traceId = event.traceId,
            submittedAt = when {
                job.submittedAt > 0L -> job.submittedAt
                event.state == JobStatus.SUBMITTED || event.state == JobStatus.SPOOLING || event.state == JobStatus.PRINTING ||
                    event.state == JobStatus.UNKNOWN || event.state == JobStatus.COMPLETED || event.state == JobStatus.SUCCESS -> event.updatedAt
                else -> 0L
            },
            completedAt = when (event.state) {
                JobStatus.COMPLETED,
                // 50.4: SUCCESS is a confirmed final state too; without a finish time it sorts by createdAt.
                JobStatus.SUCCESS,
                JobStatus.FAILED,
                JobStatus.CANCELED -> event.updatedAt
                else -> job.completedAt
            },
            message = event.message,
            // The key travels with the sentence it keys, not with the row: an event that words the message itself
            // clears it. A key left behind after its sentence was replaced would draw the screen's line for a case
            // this row is no longer in.
            messageKey = event.messageKey,
            messageParams = event.messageParams,
            // Kept across later events. A new failure replaces it, so a retry that fails without a code never shows the old one.
            errorCode = if (event.state == JobStatus.FAILED) event.errorCode else (event.errorCode ?: job.errorCode)
        )
    }

    private fun update(
        traceId: String,
        state: JobStatus,
        progressPercent: Int,
        truthfulEstimate: Boolean,
        source: String,
        message: String,
        errorCode: String? = null,
        messageKey: String = "",
        messageParams: String = ""
    ): JobEvent {
        val event = JobEvent(
            traceId = traceId,
            state = state,
            progressPercent = progressPercent,
            truthfulEstimate = truthfulEstimate,
            statusSource = source,
            updatedAt = System.currentTimeMillis(),
            message = message,
            errorCode = errorCode,
            messageKey = messageKey,
            messageParams = messageParams
        )
        latestByTrace[traceId] = event
        return event
    }
}
