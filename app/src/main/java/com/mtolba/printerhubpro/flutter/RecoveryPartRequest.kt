package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.PrintRecoveryAudit.Approval
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan
import kotlin.coroutines.cancellation.CancellationException

/**
 * Spec 36.4 bridge flow for starting a recovery part. The plan is computed on the host and is never taken from
 * Dart. Only the exact text "GRANTED" approves; anything else (null, "granted", "DECLINED", "") sends nothing and
 * does not even build the part. The repository's startRecoveryPart writes the audit lines (auditRecovery, with
 * plan.audit, the cause and the approval) before it submits.
 * The part type is generic so this runs without the repository.
 */
object RecoveryPartRequest {
    const val GRANTED = "GRANTED"

    suspend fun <T> run(
        approvalText: String?,
        planProvider: suspend () -> Plan?,
        partPlanProvider: suspend (Plan) -> Result<T>,
        start: suspend (Plan, Approval, T) -> Result<Unit>,
        refusal: (Throwable) -> String?
    ): Map<String, Any?> {
        if (approvalText != GRANTED) {
            return failed("APPROVAL_NOT_GRANTED", "The user has not approved continuing this job.")
        }
        val plan = planProvider()
            ?: return failed("NO_RECOVERY_PLAN", "No recovery plan can be built for this job.")
        val part = partPlanProvider(plan).getOrElse { return fromFailure(it, refusal) }
        return start(plan, Approval.GRANTED, part).fold(
            onSuccess = { mapOf("ok" to true) },
            onFailure = { fromFailure(it, refusal) }
        )
    }

    private fun failed(code: String, message: String): Map<String, Any?> =
        mapOf("ok" to false, "code" to code, "message" to message)

    private fun fromFailure(e: Throwable, refusal: (Throwable) -> String?): Map<String, Any?> {
        if (e is CancellationException) throw e
        return failed(refusal(e) ?: "START_FAILED", e.message ?: "")
    }
}
