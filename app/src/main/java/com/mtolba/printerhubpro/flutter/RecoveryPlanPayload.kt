package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitKey

/**
 * Spec 34 bridge shape for PrinterRepository.recoveryPlanFor. Every Plan field is passed through; nothing is
 * computed or defaulted here. A null plan (journal lacks the job, its needs or a unit plan) is ok=false with
 * error NO_RECOVERY_PLAN and no `plan` key; the evidence gaps are returned either way.
 */
object RecoveryPlanPayload {
    private fun unit(jobId: String, k: UnitKey): Map<String, Any?> = mapOf(
        "copyIndex" to k.copyIndex,
        "pageIndex" to k.pageIndex,
        "sequenceIndex" to k.sequenceIndex,
        "side" to k.side,
        "stableKey" to k.stableKey(jobId)
    )

    fun planMap(p: Plan): Map<String, Any?> = mapOf(
        "jobId" to p.jobId,
        "targetPrinterId" to p.targetPrinterId,
        "targetPrinterName" to p.targetPrinterName,
        "toResend" to p.toResend.map { unit(p.jobId, it) },
        "confirmed" to p.confirmed.map { unit(p.jobId, it) },
        "unknown" to p.unknown.map { unit(p.jobId, it) },
        "copiesCompleted" to p.copiesCompleted,
        "copiesUntouched" to p.copiesUntouched,
        "duplicateRisk" to p.duplicateRisk,
        "needsUserApproval" to p.needsUserApproval,
        "autoContinueAllowed" to p.autoContinueAllowed,
        "orderPreserved" to p.orderPreserved,
        "evidenceLevel" to p.evidenceLevel.name,
        "evidenceStale" to p.evidenceStale,
        "mismatches" to p.mismatches.map {
            mapOf("setting" to it.setting, "original" to it.original, "replacement" to it.replacement, "material" to it.material)
        },
        "reasons" to p.reasons.map { mapOf("code" to it.code, "textAr" to it.textAr, "source" to it.source) },
        "audit" to p.audit,
        "idempotencyKeys" to p.idempotencyKeys
    )

    fun of(plan: Plan?, evidenceGaps: List<String>): Map<String, Any?> =
        if (plan == null) mapOf("ok" to false, "error" to "NO_RECOVERY_PLAN", "evidenceGaps" to evidenceGaps)
        else mapOf("ok" to true, "plan" to planMap(plan), "evidenceGaps" to evidenceGaps)
}
