package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitKey

/**
 * Spec 34 bridge shape for PrinterRepository.recoveryPlanFor. Every Plan field is passed through; nothing is
 * computed or defaulted here. A null plan (journal lacks the job, its needs or a unit plan) is ok=false with
 * error NO_RECOVERY_PLAN and no `plan` key; the evidence gaps are returned either way.
 *
 * 50.45: when the user named a printer, the answer carries preferredTargetPrinterId back plus whether the plan
 * honoured it (preferredTargetUsed) or refused it (preferredTargetRefused). Refused covers both "no target" and the
 * case that must never happen silently - a plan whose target is some other printer than the one he picked - so the
 * card can say which happened instead of showing a printer he did not choose as if he had.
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
        "originalPrinterId" to p.originalPrinterId,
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
        "idempotencyKeys" to p.idempotencyKeys,
        // 34.14: which sources answered when the evidence was collected. Empty means the plan was built from units
        // handed in directly. The gaps travel beside the plan (evidenceGaps), not inside it.
        "evidenceSources" to p.evidenceSources,
        // 34.11: the settings the plan says it preserves, so the card can state them instead of asserting
        // that "the rest" will come out the same. null and empty are "the job did not say", never a value.
        "collate" to p.collate,
        "duplex" to p.duplex,
        "flipEdge" to p.flipEdge,
        "paperSizes" to p.paperSizes
    )

    fun of(
        plan: Plan?,
        evidenceGaps: List<String>,
        preferredTargetPrinterId: String? = null
    ): Map<String, Any?> {
        val base =
            if (plan == null) mapOf<String, Any?>("ok" to false, "error" to "NO_RECOVERY_PLAN", "evidenceGaps" to evidenceGaps)
            else mapOf<String, Any?>("ok" to true, "plan" to planMap(plan), "evidenceGaps" to evidenceGaps)
        val preferred = preferredTargetPrinterId?.trim().orEmpty()
        if (preferred.isEmpty()) return base
        val target = plan?.targetPrinterId
        return base + mapOf(
            "preferredTargetPrinterId" to preferred,
            "preferredTargetUsed" to (target == preferred),
            "preferredTargetRefused" to (plan != null && target != preferred)
        )
    }
}
