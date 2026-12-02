package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.PrintRecoveryOnStart.RecoveryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §34: what the app can say about interrupted jobs at start.
 *
 * Inputs are built directly as [JobCheckpoint] values, which is the journal's own record type, so a
 * failing assertion points at the description logic and not at a store or a clock.
 */
class PrintRecoveryOnStartTest {

    private fun checkpoint(
        key: String,
        stage: CheckpointStage,
        copies: Int = 0,
        pagesPerCopy: Int = 0,
        submitted: Int = 0,
        accepted: Int = 0,
        confirmed: Int = 0,
        updatedAtMs: Long = 1_000L,
        detail: String = "",
        printerId: String = "printer-1",
        attempt: Int = 1
    ) = JobCheckpoint(
        idempotencyKey = key,
        printerId = printerId,
        stage = stage,
        attempt = attempt,
        updatedAtMs = updatedAtMs,
        detail = detail,
        progress = JobProgress(
            copies = copies,
            pagesPerCopy = pagesPerCopy,
            lastSubmittedUnit = submitted,
            lastAcceptedUnit = accepted,
            lastConfirmedUnit = confirmed
        )
    )

    @Test
    fun emptyJournalProducesEmptyReport() {
        val report = PrintRecoveryOnStart.report(emptyList(), nowMs = 5_000L)
        assertTrue(report.isEmpty)
        assertEquals(0, report.terminalCount)
        assertEquals(0, report.needsAttentionCount)
        assertEquals(0, report.unmeasuredCount)
        assertTrue(report.needsAttention.isEmpty())
    }

    @Test
    fun completedJobIsTerminalAndIsNotAttention() {
        val item = PrintRecoveryOnStart.describe(
            checkpoint("k-done", CheckpointStage.COMPLETED, copies = 2, pagesPerCopy = 3, submitted = 6, accepted = 6, confirmed = 6),
            nowMs = 5_000L
        )
        assertEquals(RecoveryState.TERMINAL, item.state)
        assertFalse(item.unmeasured)
        assertEquals(6, item.confirmedUnits)
        assertEquals(0, item.uncertainUnits)
        assertEquals(0, item.remainingUnits)
        assertEquals(6, item.totalUnits)
    }

    @Test
    fun failedJobIsTerminal() {
        val item = PrintRecoveryOnStart.describe(
            checkpoint("k-failed", CheckpointStage.FAILED, copies = 1, pagesPerCopy = 4, submitted = 2, confirmed = 1),
            nowMs = 5_000L
        )
        assertEquals(RecoveryState.TERMINAL, item.state)
    }

    @Test
    fun unitsInFlightAreReportedAsPossiblyOnPaper() {
        // 5 copies of 4 pages = 20 units. 8 confirmed, 12 submitted: the four between them may be on paper.
        val item = PrintRecoveryOnStart.describe(
            checkpoint("k-uncertain", CheckpointStage.SENDING, copies = 5, pagesPerCopy = 4, submitted = 12, accepted = 12, confirmed = 8),
            nowMs = 5_000L
        )
        assertEquals(RecoveryState.UNCERTAIN_UNITS_ON_PAPER, item.state)
        assertEquals(8, item.confirmedUnits)
        assertEquals(4, item.uncertainUnits)
        assertEquals(12, item.remainingUnits)
        assertEquals(20, item.totalUnits)
        assertFalse(item.unmeasured)
    }

    @Test
    fun planWithNothingInFlightIsResumableAndZeroIsARealZero() {
        val item = PrintRecoveryOnStart.describe(
            checkpoint("k-fresh", CheckpointStage.SENDING, copies = 5, pagesPerCopy = 4),
            nowMs = 5_000L
        )
        assertEquals(RecoveryState.RESUMABLE_FROM_RECORDED_UNITS, item.state)
        // A plan was recorded, so zero confirmed is a measurement, not an absence.
        assertEquals(0, item.confirmedUnits)
        assertEquals(0, item.uncertainUnits)
        assertEquals(20, item.remainingUnits)
        assertEquals(20, item.totalUnits)
    }

    @Test
    fun checkpointWithNoRecordedPlanReportsNullsAndItsOwnState() {
        // The journal wrote this before any plan existed: copies and pagesPerCopy are both 0.
        val item = PrintRecoveryOnStart.describe(
            checkpoint("k-noplan", CheckpointStage.SENDING, detail = "sent, nothing recorded"),
            nowMs = 5_000L
        )
        assertEquals(RecoveryState.NO_PROGRESS_RECORDED, item.state)
        assertTrue(item.unmeasured)
        // Absence is null, never zero: "we cannot tell you" is not "nothing printed".
        assertNull(item.confirmedUnits)
        assertNull(item.uncertainUnits)
        assertNull(item.remainingUnits)
        assertNull(item.totalUnits)
        assertEquals("sent, nothing recorded", item.recordedDetail)
    }

    @Test
    fun ageIsMeasuredFromTheRecordAndNullWhenTheRecordHasNoTime() {
        val timed = PrintRecoveryOnStart.describe(
            checkpoint("k-timed", CheckpointStage.SENDING, copies = 1, pagesPerCopy = 2, updatedAtMs = 1_000L),
            nowMs = 5_000L
        )
        assertEquals(4_000L, timed.ageMs)
        assertEquals(1_000L, timed.recordedAtMs)

        val untimed = PrintRecoveryOnStart.describe(
            checkpoint("k-untimed", CheckpointStage.SENDING, copies = 1, pagesPerCopy = 2, updatedAtMs = 0L),
            nowMs = 5_000L
        )
        assertNull(untimed.ageMs)
    }

    @Test
    fun reportCountsEachCategoryAndKeepsOrder() {
        val checkpoints = listOf(
            checkpoint("a-terminal", CheckpointStage.COMPLETED, copies = 1, pagesPerCopy = 1, submitted = 1, confirmed = 1),
            checkpoint("b-resumable", CheckpointStage.PREPARED, copies = 2, pagesPerCopy = 2),
            checkpoint("c-uncertain", CheckpointStage.SENDING, copies = 2, pagesPerCopy = 2, submitted = 3, confirmed = 1),
            checkpoint("d-noplan", CheckpointStage.SENDING)
        )
        val report = PrintRecoveryOnStart.report(checkpoints, nowMs = 5_000L)
        assertEquals(4, report.items.size)
        assertEquals(1, report.terminalCount)
        assertEquals(3, report.needsAttentionCount)
        assertEquals(1, report.unmeasuredCount)
        assertEquals(listOf("a-terminal", "b-resumable", "c-uncertain", "d-noplan"), report.items.map { it.key })
        assertEquals(listOf("b-resumable", "c-uncertain", "d-noplan"), report.needsAttention.map { it.key })
    }

    @Test
    fun acceptedStageWithNothingUnconfirmedIsResumable() {
        val item = PrintRecoveryOnStart.describe(
            checkpoint("k-accepted", CheckpointStage.ACCEPTED, copies = 1, pagesPerCopy = 3, submitted = 3, accepted = 3, confirmed = 3),
            nowMs = 5_000L
        )
        assertEquals(RecoveryState.RESUMABLE_FROM_RECORDED_UNITS, item.state)
        assertEquals(0, item.remainingUnits)
    }
}
