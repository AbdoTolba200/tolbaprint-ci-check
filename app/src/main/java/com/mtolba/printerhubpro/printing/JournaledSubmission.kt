package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.CancellationException

/**
 * Wraps one print submission with durable checkpoints (spec 34). Runs inside
 * PrintSubmissionGuard. Never resends anything by itself.
 *
 * - AlreadySent / InFlight: rejected like the guard does.
 * - NeedsUserConfirmation (an earlier attempt may have printed): this call is refused with
 *   a plain explanation and the key is released, so pressing print again is the explicit
 *   confirmation. One speed bump, never a silent resend and never a permanent block.
 * - Uncertain transport outcome or cancellation during send: stored as "may have printed".
 */
suspend fun <T> JobCheckpointJournal.runJournaled(
    key: String,
    printerId: String,
    /**
     * true (legacy): the first press is refused and the second press proceeds. Set false once the
     * app shows the choice dialog, so only an explicit [JobCheckpointJournal.resolveInterrupted]
     * re-arms the key.
     */
    secondPressConfirms: Boolean = true,
    /**
     * Called once, at the moment this submission is actually being sent: the checkpoint has been
     * written as SENDING and the block is about to run. A caller that mirrors submissions elsewhere
     * (the queue) hooks here rather than before the call, so a submission the journal refused -
     * AlreadySent, InFlight, NeedsUserConfirmation - never looks like a job that started.
     */
    onProceed: (() -> Unit)? = null,
    /**
     * What the job needs, recorded between begin and markSending so a job that goes out can be
     * recovered later. null records nothing: no page count or size is ever defaulted here.
     */
    needs: RecordedJobNeeds? = null,
    /** 36.4: when this submission is one part of a job split across printers, the group it belongs to. */
    groupKey: String? = null,
    /** 36.4: this part's position inside [groupKey]. */
    partIndex: Int? = null,
    /**
     * 34.4: the printer's own handle for this job, read after the block ran. Empty when the transport
     * answered without one: the ACCEPTED entry then records no id, and nothing is invented to fill it.
     */
    acceptedJobId: () -> String = { "" },
    block: suspend () -> Result<T>
): Result<T> {
    when (begin(key, printerId, groupKey, partIndex)) {
        is BeginDecision.Proceed -> Unit
        is BeginDecision.AlreadySent -> return Result.failure(
            IllegalStateException("Duplicate print submission blocked: the printer already accepted this same request a moment ago.")
        )
        is BeginDecision.InFlight -> return Result.failure(
            IllegalStateException("Duplicate print submission blocked: the same request is already running.")
        )
        is BeginDecision.NeedsUserConfirmation -> {
            if (secondPressConfirms) confirmResend(key)
            return Result.failure(
                InterruptedSendException(
                    key,
                    "An earlier attempt of this exact print may already have printed. Check the printer, " +
                        "then choose: continue from a page, or send the whole job again."
                )
            )
        }
    }
    if (needs != null) {
        recordNeeds(key, needs)
        // 34.2: the plan the unit watermarks are measured in, written while the numbers are still known.
        // The pages one copy prints are the selection when the job has one, else the document's own count.
        // A job with neither stays without a plan, and its units are never invented to fill the gap.
        // Written once: a second attempt under the same key keeps the watermarks the first one recorded,
        // and setPlan would replace them with a fresh zeroed plan.
        val pagesPerCopy = needs.selectedPages ?: needs.pages
        val copies = needs.copies
        // hasPlan, not progressOf(key) == null: progress is non-nullable with a default, so that
        // check could never be true and the plan was never written from here at all.
        if (pagesPerCopy != null && copies != null && !hasPlan(key)) setPlan(key, copies, pagesPerCopy)
    }
    markSending(key)
    onProceed?.invoke()
    val result = try {
        block()
    } catch (c: CancellationException) {
        markUncertain(key, "Canceled while sending")
        throw c
    } catch (t: Throwable) {
        markFailed(key, t.message ?: t.javaClass.simpleName)
        throw t
    }
    result.fold(
        onSuccess = {
            // 34.2 / 34.7: a successful submit is the printer ACCEPTING the job, not paper coming
            // out. These two were written together here, so a job the user had only just handed
            // over showed as finished. Completion is recorded only from evidence that the printer
            // actually finished it - markCompletedConfirmed - and an accepted job stays resumable
            // until that evidence arrives.
            markAccepted(key, printerJobId = acceptedJobId(), source = "IPP_PRINT_JOB_RESPONSE")
        },
        onFailure = { e ->
            // 11.5: a refusal lands here too, and FAILED is the right state for it even though the word
            // reads wrong. At this level FAILED means "provably nothing printed", which is exactly what a
            // refusal is, and it is what gateFor() reads as Clear - the evidence that makes a retry safe.
            // A refusal is not a print failure; it is a checkpoint that says no paper came out. Do not
            // "fix" this by skipping refusals: a key left at SENDING would block the retry instead, which
            // is the opposite of what a person who was refused needs.
            if (e is PrintOutcomeUncertainException) markUncertain(key, e.message ?: "Uncertain outcome")
            else markFailed(key, e.message ?: e.javaClass.simpleName)
        }
    )
    return result
}
