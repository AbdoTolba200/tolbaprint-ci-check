package com.mtolba.printerhubpro.flutter

import kotlin.coroutines.cancellation.CancellationException

/**
 * Spec 34.25 bridge flow for answering a recovery plan.
 *
 * The screen has shown the user a plan; [approved] is that answer and [expectedTargetPrinterId] is the printer the plan
 * named (null when it named the original). The repository rebuilds the plan at the moment of the answer and refuses
 * with PLAN_CHANGED when it now points somewhere else, so a plan a screen is holding is never acted on after the facts
 * moved. A decline is recorded on the checkpoint and sends nothing; an approval continues the job on the printer the
 * user was shown.
 *
 * This is the answer path and the send path at once: the repository records the answer on the checkpoint and then
 * starts the part itself, so a caller cannot reach a send without the user's answer in the journal.
 */
object RecoveryAnswerRequest {

    /**
     * [originalKey] is the job's stable submission key - the same one getRecoveryPlan takes and the one
     * getInterruptedSends reports as submissionKey - not a job row id. [answer] is the repository call; [refusal] turns
     * its failure into the stable code the screen shows (null when the failure carries none).
     */
    suspend fun run(
        originalKey: String?,
        approved: Boolean?,
        expectedTargetPrinterId: String?,
        answer: suspend (key: String, approved: Boolean, expectedTargetPrinterId: String?) -> Result<Unit>,
        refusal: (Throwable) -> String?
    ): Map<String, Any?> {
        val key = originalKey?.trim().orEmpty()
        if (key.isEmpty()) {
            return failed("MISSING_ORIGINAL_KEY", "The answer did not name the job it belongs to.")
        }
        val decision = approved ?: return failed("MISSING_ANSWER", "The answer did not say whether to continue.")
        val expected = expectedTargetPrinterId?.trim()?.takeIf { it.isNotEmpty() }
        return answer(key, decision, expected).fold(
            onSuccess = { mapOf("ok" to true) },
            onFailure = { fromFailure(it, refusal) }
        )
    }

    private fun failed(code: String, message: String): Map<String, Any?> =
        mapOf("ok" to false, "code" to code, "message" to message)

    private fun fromFailure(e: Throwable, refusal: (Throwable) -> String?): Map<String, Any?> {
        if (e is CancellationException) throw e
        return failed(refusal(e) ?: "ANSWER_FAILED", e.message ?: "")
    }
}
