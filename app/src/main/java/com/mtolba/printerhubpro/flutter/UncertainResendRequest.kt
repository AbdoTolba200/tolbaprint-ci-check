package com.mtolba.printerhubpro.flutter

import kotlin.coroutines.cancellation.CancellationException

/**
 * Spec 50.45 bridge flow for resending the pages the printer never confirmed.
 *
 * This is the guarded path. The screen has already asked twice: the first answer continues the safe remainder, and
 * this one is a second, explicit question whose words name duplication. [explicit] is that second answer, and the
 * host refuses anything that is not literally true - a control that is merely on screen, or a caller that forgot the
 * flag, sends nothing. [expectedTargetPrinterId] is the printer the plan the user was shown named; the repository
 * rebuilds the plan at this moment and refuses with PLAN_CHANGED when it now points somewhere else.
 *
 * Sends exactly the unconfirmed units: the repository builds the part from that list alone and the transport approval
 * it grants is consumed by that one send.
 */
object UncertainResendRequest {

    suspend fun run(
        originalKey: String?,
        expectedTargetPrinterId: String?,
        explicit: Boolean?,
        resend: suspend (key: String, expectedTargetPrinterId: String?) -> Result<Unit>,
        refusal: (Throwable) -> String?
    ): Map<String, Any?> {
        val key = originalKey?.trim().orEmpty()
        if (key.isEmpty()) {
            return failed("MISSING_ORIGINAL_KEY", "The request did not name the job it belongs to.")
        }
        // Not "falsy means no": absent is a caller that did not answer the second question, and it is refused the same
        // way an explicit "no" would be, with nothing sent.
        if (explicit != true) {
            return failed(
                "NOT_EXPLICIT",
                "The pages the printer never confirmed are only resent after a second, explicit confirmation, and this request did not carry one."
            )
        }
        val expected = expectedTargetPrinterId?.trim()?.takeIf { it.isNotEmpty() }
        return resend(key, expected).fold(
            onSuccess = { mapOf("ok" to true) },
            onFailure = { fromFailure(it, refusal) }
        )
    }

    private fun failed(code: String, message: String): Map<String, Any?> =
        mapOf("ok" to false, "code" to code, "message" to message)

    private fun fromFailure(e: Throwable, refusal: (Throwable) -> String?): Map<String, Any?> {
        if (e is CancellationException) throw e
        return failed(refusal(e) ?: "RESEND_FAILED", e.message ?: "")
    }
}
