package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.repo.UnidentifiedPrinterRefused

/** What the journal says about the original send of a job the user wants to retry. */
sealed class RetryGate {
    /** Nothing in the journal blocks a retry (no entry, not yet sent, or provably failed). */
    object Clear : RetryGate()

    /** The earlier send may have printed. The user must choose (existing resume/resend dialog). */
    data class DecisionRequired(val key: String) : RetryGate()

    /** The printer already acknowledged the original, or it is still being sent. Never resend. */
    data class Blocked(val stage: CheckpointStage) : RetryGate()

    /** The cached bytes are not the ones the cache record describes. Sending them would print the wrong document. */
    object CacheMismatch : RetryGate()
}

/**
 * Key and effective payload of one send, plus which printer and document it was.
 * [documentHash] is the hash the submission key was built from (stored at write time, never
 * recovered from the key): two documents that share a name are still two different documents.
 */
data class RetryRecord(
    val key: String,
    val printerId: String,
    val documentName: String,
    val documentHash: String,
    val payload: PrintPayload
)

/**
 * Written together with the cached bytes (last_job_payload.bin) and the lastJob* settings, on a
 * successful send only. [size] and [sha1] identify the cached bytes (file) or text.
 */
data class RetryCache(val record: RetryRecord, val protocol: String, val kind: String, val size: Long, val sha1: String)

/** What a retry asks the journal about, and which settings it replays. */
data class RetryBasis(val gateKey: String?, val payload: PrintPayload?)

/**
 * Pure retry rules, kept free of Android types so plain JUnit covers them.
 * PrinterRepository.retryJob and the Flutter bridge's canRetry both use this one policy.
 */
object RetryGatePolicy {
    const val DECISION_MESSAGE =
        "An earlier attempt of this exact print may already have printed. Check the printer, " +
            "then choose: continue from a page, or send the whole job again."

    /**
     * [key] is the remembered submission key of the original job (null = none remembered).
     * No journal entry means Clear: a manual press on an older job is the user's own decision.
     */
    fun gateFor(key: String?, checkpoint: JobCheckpoint?): RetryGate {
        if (key == null) return RetryGate.Clear
        val cp = checkpoint ?: return RetryGate.Clear
        // Head folded INTERRUPTED_UNCERTAIN into UNKNOWN (JobCheckpointJournal maps the old stored stage to it), so
        // UNKNOWN is the decision state. PRINTING is Blocked: ACCEPTED is already Blocked and PRINTING is further
        // along the same road, so a second copy of a page that may already have come out stays impossible.
        return when (cp.stage) {
            CheckpointStage.UNKNOWN -> RetryGate.DecisionRequired(key)
            CheckpointStage.SENDING,
            CheckpointStage.ACCEPTED,
            CheckpointStage.PRINTING,
            CheckpointStage.COMPLETED -> RetryGate.Blocked(cp.stage)
            CheckpointStage.PREPARED,
            CheckpointStage.FAILED -> RetryGate.Clear
        }
    }

    /**
     * Chooses the evidence for a retry on [printerId].
     *
     * - No cache record for this printer: nothing was ever sent successfully from here, there are no
     *   cached bytes to replay, and the caller has nothing to gate. (canRetryJob is already false then.)
     * - The newest attempt matches the cache on printer, document name AND document hash: it is the
     *   job being retried. Ask the journal about ITS key and replay ITS settings, with the cached bytes.
     * - Otherwise the newest attempt is some other document (a different hash is a different document
     *   even when the name matches) and says nothing about this job: no journal evidence (allow),
     *   replay the cached send's own settings.
     */
    fun basis(cache: RetryCache?, attempt: RetryRecord?, printerId: String?): RetryBasis {
        if (cache == null || printerId == null || cache.record.printerId != printerId) return RetryBasis(null, null)
        val same = attempt?.takeIf {
            it.printerId == printerId &&
                it.documentName == cache.record.documentName &&
                it.documentHash == cache.record.documentHash
        }
        return if (same != null) RetryBasis(same.key, same.payload) else RetryBasis(null, cache.record.payload)
    }

    /** True when the cached bytes (or text) are still the ones the cache record describes. A null hash (file gone) never matches. */
    fun cacheMatches(cache: RetryCache, actualSha1: String?): Boolean = actualSha1 != null && actualSha1 == cache.sha1

    /**
     * The range a reprint replays. It is the range of the payload that was actually sent: "All" when
     * the sent bytes were already filtered to the selected pages, otherwise the original range
     * (sent as the IPP page-ranges attribute). Unknown original (older job) = "All".
     */
    fun reprintPageRange(original: String?): String = original?.trim()?.ifBlank { "All" } ?: "All"

    /**
     * The original job's settings when remembered, else the printer's current defaults.
     *
     * requestTraceId is deliberately cleared: a retry is a NEW attempt and gets its own trace id.
     * Replaying the original's would file this attempt's job tracking and pipeline logs under the id
     * of a send that may already have printed, so nothing downstream could tell the two attempts
     * apart. The submission key does not include the trace id, so duplicate protection is unaffected
     * either way - this is about which attempt the id points at, not about whether it is safe to send.
     */
    fun reprintPayload(original: PrintPayload?, defaults: PrintPayload): PrintPayload =
        (original ?: defaults).copy(requestTraceId = "")

    /**
     * A refusal that asks the user to decide is not a failed job and must not create a history row.
     *
     * 11.7 named the refusals one by one, because the only ancestor they shared was IllegalStateException,
     * and that is also what a genuine local failure looks like (`error("...")`): excluding the ancestor
     * would have swallowed real failures. 11.5 gave the refusals a type of their own - PrintRefused, thrown
     * at every site where the app refuses a job before anything reaches a printer, with OfficeRefused as its
     * subclass - so that ancestor is now worth excluding, and the last check below cannot fall behind the
     * next refusal somebody adds.
     *
     * Every one of these is thrown before anything reached a printer, so a row written for one of them would
     * say FAILED about a send nobody attempted, and registerFailure would then read an IPP error code out of
     * a sentence the app wrote itself. The reprint path at PrinterRepository.kt:5469 is the caller, and it is
     * the only one.
     */
    fun shouldRecordFailedJob(error: Throwable): Boolean =
        error !is InterruptedSendException &&
            error !is JobSettingsRefused &&
            error !is PrinterSendsFrozenRefused &&
            error !is UnidentifiedPrinterRefused &&
            error !is PrintDecisionChangedException &&
            error !is PrintRefused
}
