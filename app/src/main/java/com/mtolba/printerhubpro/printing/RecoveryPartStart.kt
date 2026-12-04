package com.mtolba.printerhubpro.printing

/**
 * 36.4: the decision half of starting a recovery part, kept apart from the repository so it runs
 * against a journal and nothing else. Pure: it reads the journal and returns, it writes nothing.
 * Written, not compiled, not run.
 *
 * What it will not do: pick pages (the planner already did), choose a printer (the plan names
 * one), or treat anything but an explicit GRANTED as the user's approval.
 */
object RecoveryPartStart {

    sealed class Decision {
        /** Start the part on [printerId], journaled as part [partIndex] of [groupKey]. */
        data class Go(
            val printerId: String,
            val groupKey: String,
            val partIndex: Int,
            /** Where the original sits in [groupKey]: its own index when it already has one, else 0. */
            val originalPartIndex: Int,
            /** The original's recorded needs with only the page count of this part set, or null when the original recorded none. */
            val needs: RecordedJobNeeds?,
            val unitCount: Int
        ) : Decision()

        data class Refused(val code: String, val message: String) : Decision()
    }

    fun decide(
        journal: JobCheckpointJournal,
        originalKey: String,
        plan: PrintRecoveryPlanner.Plan,
        approval: PrintRecoveryAudit.Approval
    ): Decision {
        if (originalKey.isBlank()) {
            return Decision.Refused("NO_ORIGINAL", "No original job was named.")
        }
        val original = journal.get(originalKey)
            ?: return Decision.Refused("UNKNOWN_ORIGINAL", "The original job is not in the journal any more.")
        if (plan.jobId != originalKey) {
            return Decision.Refused("PLAN_FOR_ANOTHER_JOB", "The recovery plan was made for a different job.")
        }
        val target = plan.targetPrinterId
        if (target.isNullOrBlank()) {
            return Decision.Refused("NO_TARGET_PRINTER", "The plan has no printer to continue on.")
        }
        if (approval != PrintRecoveryAudit.Approval.GRANTED) {
            return Decision.Refused("NO_APPROVAL", "The user has not approved sending this part.")
        }
        if (plan.toResend.isEmpty()) {
            return Decision.Refused("NOTHING_TO_SEND", "No unit is known to have missed the paper, so there is nothing safe to send.")
        }
        val groupKey = original.groupKey?.takeIf { it.isNotBlank() } ?: originalKey
        val highest = journal.partsOf(groupKey).mapNotNull { it.partIndex }.maxOrNull() ?: 0
        val pageCount = plan.toResend.map { it.pageIndex }.distinct().size
        return Decision.Go(
            printerId = target,
            groupKey = groupKey,
            partIndex = highest + 1,
            originalPartIndex = original.partIndex ?: 0,
            needs = original.needs?.copy(selectedPages = pageCount),
            unitCount = plan.toResend.size
        )
    }

    /**
     * Puts the original into the group before the part is written, so the group status counts both.
     * False (nothing changed) when the journal refuses: the original already sits in a different
     * group or index, or the index is taken by another checkpoint. The caller must then not write the part.
     */
    fun claimGroup(journal: JobCheckpointJournal, originalKey: String, go: Decision.Go): Boolean =
        journal.assignGroup(originalKey, go.groupKey, go.originalPartIndex)
}
