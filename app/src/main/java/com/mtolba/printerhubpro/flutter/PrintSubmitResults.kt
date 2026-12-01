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
}
