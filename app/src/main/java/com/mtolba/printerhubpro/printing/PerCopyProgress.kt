package com.mtolba.printerhubpro.printing

/**
 * 11.1: the job centre's per-copy reading of a job, from the journal record it already keeps.
 *
 * Why this exists: the record has been per copy and per page since 34.2 ([JobProgress.unitOf],
 * `recordUnitSubmitted` / `recordUnitAccepted` / `recordUnitConfirmed`), but nothing read it that way.
 * JobCentre reports fourteen job-level fields, so a job whose third copy jammed reads as one failed
 * job - the user cannot see that copies 1 and 2 are on paper and copy 3 stopped at page 4.
 *
 * One classification, not a second one: the pages are classified by
 * [PrintRecoveryPlanner.fromJournalUnits], the same function the recovery planner uses, so the job
 * centre and the recovery plan cannot disagree about which pages are confirmed, which may have come
 * out, and which never started.
 *
 * Two silences are kept apart, because they mean different things:
 *  - a copy whose pages are all NOT_STARTED was planned and never submitted - that is a fact;
 *  - a record that never stored the plan ([Reading.planRecorded] false) says nothing per copy at all,
 *    and this reading returns no copies rather than a list of zeros. A zero there would read as "this
 *    copy printed nothing", which is the opposite of "we do not know".
 */
object PerCopyProgress {

    enum class CopyState {
        /** Every page of this copy is confirmed by the printer. */
        CONFIRMED,

        /** Some pages are confirmed and some were handed over without confirmation: it stopped there. */
        IN_FLIGHT,

        /** The plan has this copy and nothing of it was ever submitted. */
        NOT_STARTED
    }

    data class Copy(
        /** 1-based, the number the user counts copies by. */
        val copyIndex: Int,
        val pages: Int,
        val confirmedPages: Int,
        /** Handed to the printer and never confirmed: may or may not be on paper. */
        val unknownPages: Int,
        val notStartedPages: Int,
        val state: CopyState
    ) {
        /**
         * The page this copy stopped at, 1-based, or null when it is finished or never began.
         * "Stopped at page 4" means pages 1-3 are confirmed and page 4 is not.
         */
        val stoppedAtPage: Int? get() = if (state == CopyState.IN_FLIGHT) confirmedPages + 1 else null
    }

    data class Reading(val copies: List<Copy>, val planRecorded: Boolean) {
        val confirmedCopies: Int get() = copies.count { it.state == CopyState.CONFIRMED }
        val untouchedCopies: List<Int> get() = copies.filter { it.state == CopyState.NOT_STARTED }.map { it.copyIndex }

        /** True when at least one copy stopped part way, which is the case the job centre exists for. */
        val anyStopped: Boolean get() = copies.any { it.state == CopyState.IN_FLIGHT }
    }

    /** The reading for one journal record. [JobProgress] is the record's own progress field. */
    fun of(progress: JobProgress): Reading {
        val copies = progress.copies
        val pages = progress.pagesPerCopy
        if (copies <= 0 || pages <= 0) return Reading(copies = emptyList(), planRecorded = false)
        val units = PrintRecoveryPlanner.fromJournalUnits(
            copies = copies,
            pagesPerCopy = pages,
            lastSubmittedUnit = progress.lastSubmittedUnit,
            lastAcceptedUnit = progress.lastAcceptedUnit,
            lastConfirmedUnit = progress.lastConfirmedUnit
        )
        val byCopy = units.groupBy { it.key.copyIndex }
        val rows = (0 until copies).map { index ->
            val ofCopy = byCopy[index].orEmpty()
            val confirmed = ofCopy.count { it.state == PrintRecoveryPlanner.UnitState.CONFIRMED }
            val unknown = ofCopy.count {
                it.state == PrintRecoveryPlanner.UnitState.SUBMITTED ||
                    it.state == PrintRecoveryPlanner.UnitState.ACCEPTED ||
                    it.state == PrintRecoveryPlanner.UnitState.UNKNOWN
            }
            val notStarted = ofCopy.count { it.state == PrintRecoveryPlanner.UnitState.NOT_STARTED }
            val state = when {
                confirmed >= pages -> CopyState.CONFIRMED
                confirmed == 0 && unknown == 0 -> CopyState.NOT_STARTED
                else -> CopyState.IN_FLIGHT
            }
            Copy(
                copyIndex = index + 1,
                pages = pages,
                confirmedPages = confirmed,
                unknownPages = unknown,
                notStartedPages = notStarted,
                state = state
            )
        }
        return Reading(copies = rows, planRecorded = true)
    }
}
