package com.mtolba.printerhubpro.printing

/**
 * Spec §34: what the app can say at start about the print jobs that were in flight when it last stopped.
 *
 * The journal already answers "was something interrupted" ([JobCheckpointJournal.pendingUserDecisions]).
 * This turns that answer into the four things a person actually needs: which job, on which printer, how
 * much of it the printer confirmed, and how much of it may already be on paper.
 *
 * It sends nothing, resumes nothing and decides nothing. Every item is a fact plus the state the
 * recorded evidence supports, and the caller keeps every threshold and every decision - including
 * whether a resumable job may continue without a person, which depends on a policy this class is not
 * given and must not invent.
 *
 * One rule shapes the whole file. A checkpoint with no recorded plan has no unit counts at all, and it
 * is reported as [RecoveryState.NO_PROGRESS_RECORDED] with null counts rather than with zeros:
 * "we cannot tell you" and "nothing printed" are different answers, and only one of them is true.
 */
object PrintRecoveryOnStart {

    /**
     * What the recorded checkpoint supports saying about one interrupted job.
     *
     * The state names what the evidence shows. It is not a recommendation: [TERMINAL] is the only
     * state that says there is nothing left to decide, and even [RESUMABLE_FROM_RECORDED_UNITS] does
     * not claim a person is unnecessary - only that the record does not stand in the way.
     */
    enum class RecoveryState {
        /** The journal recorded this job as completed or failed. Nothing to recover. */
        TERMINAL,

        /** A plan was recorded, units were confirmed, and nothing was left in flight. */
        RESUMABLE_FROM_RECORDED_UNITS,

        /** Units were submitted or accepted but never confirmed, so they may already be on paper. */
        UNCERTAIN_UNITS_ON_PAPER,

        /**
         * The job was interrupted before any plan was recorded, so not one unit can be classified.
         * The job exists and its fate is unknown; that is a different answer from "nothing printed",
         * and it is the state that exists so this case is never silent.
         */
        NO_PROGRESS_RECORDED
    }

    /**
     * One interrupted job, as the app can describe it at start.
     *
     * [confirmedUnits], [uncertainUnits] and [remainingUnits] are null exactly when no plan was
     * recorded. They are never zero to mean "unknown".
     */
    data class RecoveryItem(
        val key: String,
        val printerId: String,
        val stage: CheckpointStage,
        val attempt: Int,
        /** When the journal last wrote this record, or 0 when the record carries no time. */
        val recordedAtMs: Long,
        /** How old the record is, or null when it carries no time to measure from. */
        val ageMs: Long?,
        val confirmedUnits: Int?,
        val uncertainUnits: Int?,
        val remainingUnits: Int?,
        /** Units in the whole job, or null when no plan was recorded. */
        val totalUnits: Int?,
        val state: RecoveryState,
        /** The journal's own note for this checkpoint, passed through unchanged. */
        val recordedDetail: String,
        /** 36.4: set when this job is one part of a job split across printers. */
        val groupKey: String? = null,
        val partIndex: Int? = null
    ) {
        /** True when the record cannot say how much of the job printed. */
        val unmeasured: Boolean get() = state == RecoveryState.NO_PROGRESS_RECORDED
    }

    /**
     * The whole picture at start.
     *
     * [needsAttention] is every job that is not finished - it is a count of unfinished records, not a
     * count of jobs that require action, because whether a resumable job needs a person is the
     * caller's policy to apply.
     */
    data class Report(
        val items: List<RecoveryItem>,
        val terminalCount: Int,
        val needsAttentionCount: Int,
        /** Jobs whose fate the record cannot describe at all. */
        val unmeasuredCount: Int,
        /** 36.4: one plan per split job found among the checkpoints. Empty when nothing was split. */
        val groups: List<PrintGroupRecovery.GroupPlan> = emptyList()
    ) {
        val needsAttention: List<RecoveryItem> get() = items.filter { it.state != RecoveryState.TERMINAL }
        val isEmpty: Boolean get() = items.isEmpty()
    }

    /** Builds the report for every checkpoint the journal holds, newest first is not assumed: order is the caller's. */
    /**
     * [partsOf] gives every recorded part of a group (pass `journal::partsOf`). Without it a group is
     * planned from [checkpoints] alone, which can miss a finished sibling, so a caller that has the
     * journal should pass it.
     */
    fun report(
        checkpoints: List<JobCheckpoint>,
        nowMs: Long,
        partsOf: ((String) -> List<JobCheckpoint>)? = null
    ): Report {
        val items = checkpoints.map { describe(it, nowMs) }
        val groups = checkpoints.mapNotNull { it.groupKey }.distinct().mapNotNull { key ->
            val parts = (partsOf?.invoke(key)?.takeIf { it.isNotEmpty() }
                ?: checkpoints.filter { it.groupKey == key }).sortedBy { it.partIndex ?: Int.MAX_VALUE }
            if (parts.isEmpty()) null else PrintGroupRecovery.plan(GroupStatus.of(key, parts))
        }
        return Report(
            items = items,
            terminalCount = items.count { it.state == RecoveryState.TERMINAL },
            needsAttentionCount = items.count { it.state != RecoveryState.TERMINAL },
            unmeasuredCount = items.count { it.state == RecoveryState.NO_PROGRESS_RECORDED },
            groups = groups
        )
    }

    /** Describes one checkpoint. Pure: no clock of its own, no I/O, no mutation of the input. */
    fun describe(checkpoint: JobCheckpoint, nowMs: Long): RecoveryItem {
        val progress = checkpoint.progress
        val total = progress.totalUnits
        val hasPlan = total > 0
        val state = when {
            checkpoint.stage.terminal -> RecoveryState.TERMINAL
            !hasPlan -> RecoveryState.NO_PROGRESS_RECORDED
            progress.uncertainUnits > 0 -> RecoveryState.UNCERTAIN_UNITS_ON_PAPER
            else -> RecoveryState.RESUMABLE_FROM_RECORDED_UNITS
        }
        return RecoveryItem(
            key = checkpoint.idempotencyKey,
            printerId = checkpoint.printerId,
            stage = checkpoint.stage,
            attempt = checkpoint.attempt,
            recordedAtMs = checkpoint.updatedAtMs,
            ageMs = if (checkpoint.updatedAtMs > 0L) (nowMs - checkpoint.updatedAtMs).coerceAtLeast(0L) else null,
            confirmedUnits = if (hasPlan) progress.lastConfirmedUnit else null,
            uncertainUnits = if (hasPlan) progress.uncertainUnits else null,
            remainingUnits = if (hasPlan) progress.remainingUnits else null,
            totalUnits = if (hasPlan) total else null,
            state = state,
            recordedDetail = checkpoint.detail,
            groupKey = checkpoint.groupKey,
            partIndex = checkpoint.partIndex
        )
    }
}
