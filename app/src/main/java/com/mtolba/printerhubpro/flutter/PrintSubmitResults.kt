package com.mtolba.printerhubpro.flutter

/**
 * Result shapes returned by the `submitPrintPlan` bridge method. Kept here, out of the
 * Activity, so the shape the Flutter UI depends on is unit-tested.
 */
object PrintSubmitResults {

    /**
     * `submitPrintPlan` did NOT submit: an earlier attempt of the same job may already have
     * printed, so the UI must ask the user what to do instead of retrying by itself.
     */
    const val ERROR_INTERRUPTED_SEND_DECISION_REQUIRED = "INTERRUPTED_SEND_DECISION_REQUIRED"

    fun interruptedSendDecisionRequired(submissionKey: String, message: String?): Map<String, Any?> = mapOf(
        "submitted" to false,
        "error" to ERROR_INTERRUPTED_SEND_DECISION_REQUIRED,
        "submissionKey" to submissionKey,
        "message" to (message ?: ""),
        // The engine never knows how many pages left the printer; the user reports it.
        "pagesPrintedKnown" to false,
        "interruptedAtPage" to null
    )

    /** C6: the send was deferred because the job is still waiting on its hold. Nothing sent, nothing failed. */
    const val DEFERRED_WHILE_HELD = "HOLD_STILL_WAITING"

    /**
     * `retryJob` did not send: the job is still waiting on its hold. `ok` is true because the retry was handled
     * and nothing failed; `deferred` is the fact that says nothing was sent. The job is returned unchanged, still
     * paused, so the screen can show it where it already was.
     */
    fun deferredWhileHeld(jobId: String): Map<String, Any?> = mapOf(
        "ok" to true,
        "submitted" to false,
        "deferred" to true,
        "code" to DEFERRED_WHILE_HELD,
        "jobId" to jobId
    )

    /** 62e: the payload reached the printer and no final answer came back. */
    const val ERROR_OUTCOME_UNCERTAIN = "OUTCOME_UNCERTAIN"

    /**
     * `submitPrintPlan` could not tell whether the job printed: the body reached the printer and the
     * final response was lost. Never retried automatically. The UI says the outcome is unknown and
     * tells the user to check the printer before sending again.
     */
    fun outcomeUncertain(message: String?): Map<String, Any?> = mapOf(
        "submitted" to false,
        "error" to ERROR_OUTCOME_UNCERTAIN,
        "message" to (message ?: ""),
        // The engine cannot know how much paper came out; only the user can say.
        "pagesPrintedKnown" to false
    )
}
