package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan

/**
 * 50.45 acceptance: «مع سجل يوضح مصدر كل قرار» - a record that shows the source of every decision.
 *
 * Two lines per job, written through DiagnosticsEngine under the job's own trace (the original submission key):
 * one when a plan is built, one when the user's answer is recorded. The plan line carries every reason the planner
 * produced as `CODE (source=...)`, so a reader can see which part of the app decided what; the answer line carries
 * the decision, who made it, and how many units it approves. Nothing here is user-facing copy: the reasons stay
 * codes with their source, because "NO_ALTERNATIVE (source=planner)" is a record and "no alternative" is a message.
 *
 * Not a new store: DiagnosticsEngine already keeps these lines per trace, and the journal keeps the answer itself.
 */
object RecoveryDecisionRecord {

    /** One trace line: what it says, and the fields a reader needs to follow it. */
    data class Line(val message: String, val data: Map<String, String>)

    /** The source a reason is attributed to when the planner did not name one. */
    private const val UNNAMED_SOURCE = "unstated"

    fun planBuilt(plan: Plan): Line {
        val data = linkedMapOf(
            "jobId" to plan.jobId,
            "originalPrinterId" to plan.originalPrinterId,
            "targetPrinterId" to (plan.targetPrinterId ?: ""),
            "confirmed" to plan.confirmed.size.toString(),
            "unknown" to plan.unknown.size.toString(),
            "toResend" to plan.toResend.size.toString(),
            "duplicateRisk" to plan.duplicateRisk.toString(),
            "needsUserApproval" to plan.needsUserApproval.toString(),
            "evidenceLevel" to plan.evidenceLevel.name,
            "evidenceStale" to plan.evidenceStale.toString(),
            "reasonCount" to plan.reasons.size.toString()
        )
        plan.reasons.forEachIndexed { index, reason ->
            val source = reason.source?.trim()?.ifBlank { UNNAMED_SOURCE } ?: UNNAMED_SOURCE
            data["reason.$index"] = "${reason.code} (source=$source)"
        }
        return Line("recovery plan built", data)
    }

    fun answered(plan: Plan, approved: Boolean): Line {
        val sent = if (approved) plan.toResend.size else 0
        val data = linkedMapOf(
            "jobId" to plan.jobId,
            "decision" to if (approved) "APPROVED" else "DECLINED",
            // The decision's own source: the user pressed the surface's button, and nothing else can approve.
            "source" to "user (recovery surface)",
            "explicit" to "true",
            "targetPrinterId" to (plan.targetPrinterId ?: ""),
            "originalPrinterId" to plan.originalPrinterId,
            "unitsApproved" to sent.toString(),
            "unitsNotSent" to (plan.confirmed.size + plan.unknown.size).toString()
        )
        return Line("recovery answer recorded", data)
    }

    /**
     * 50.45: the explicit second confirmation to resend pages the printer never confirmed. Its own line, because it
     * is its own decision: the count of units it approves, and the fact that the approval was explicit rather than a
     * default, are the two things a reader needs to judge it later.
     */
    fun uncertainResendApproved(plan: Plan, units: Int): Line {
        val data = linkedMapOf(
            "jobId" to plan.jobId,
            "decision" to "APPROVED_UNCERTAIN_RESEND",
            // The decision's own source: the user answered a second, explicit question naming duplication.
            "source" to "user (second confirmation)",
            "explicit" to "true",
            "units" to units.toString(),
            "targetPrinterId" to (plan.targetPrinterId ?: ""),
            "originalPrinterId" to plan.originalPrinterId
        )
        return Line("recovery uncertain resend approved", data)
    }
}
