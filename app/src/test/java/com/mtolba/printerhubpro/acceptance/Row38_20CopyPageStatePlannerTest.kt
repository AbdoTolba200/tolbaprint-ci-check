package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.JobProgress
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitKey
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitProgress
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitState
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec row 38.20, JVM half (runs in :app:testDebugUnitTest, no device). Moved from androidTest
 * because PrinterSnapshot has an `internal` constructor. The hardware half stays in
 * Row38_20CopyPageStateTest (androidTest, @Ignore).
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row38_20CopyPageStatePlannerTest {

    @Test
    fun journalWatermarksAddressCopyAndPage() {
        val plan = JobProgress.plan(copies = 2, pagesPerCopy = 3)!!
        assertEquals(6, plan.totalUnits)

        assertEquals(1, plan.unitOf(1, 1))
        assertEquals(6, plan.unitOf(2, 3))
        assertEquals("a copy outside the plan cannot exist", -1, plan.unitOf(3, 1))

        assertEquals(2, plan.copyOf(6))
        assertEquals(3, plan.pageOf(6))

        val progressed = plan.copy(lastSubmittedUnit = 4, lastAcceptedUnit = 3, lastConfirmedUnit = 2)
        assertEquals("submitted but never confirmed stays uncertain", 2, progressed.uncertainUnits)
        assertEquals("confirmed pages are subtracted from what remains", 4, progressed.remainingUnits)
    }

    @Test
    fun plannerAccountsPerCopyNotPerJob() {
        val job = "acc3820job"
        fun unit(copy: Int, page: Int, state: UnitState) = UnitProgress(
            key = UnitKey(copyIndex = copy, pageIndex = page, sequenceIndex = copy * 3 + page),
            state = state,
            evidence = "acceptance-test",
            updatedAtMs = 1_000L,
            originJobId = job
        )
        val progress = listOf(
            unit(0, 0, UnitState.CONFIRMED),
            unit(0, 1, UnitState.CONFIRMED),
            unit(0, 2, UnitState.CONFIRMED),
            unit(1, 0, UnitState.NOT_STARTED),
            unit(1, 1, UnitState.NOT_STARTED),
            unit(1, 2, UnitState.NOT_STARTED)
        )
        val printer = PrinterSnapshot(printerId = "p1", displayName = "P1", reachable = true)
        val plan = PrintRecoveryPlanner.plan(
            jobId = job,
            needs = JobNeeds(pages = 3, copies = 2),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer),
            policy = PrintRecoveryPlanner.Policy(),
            nowMs = 2_000L
        )
        assertEquals("copy 0 is done at page level", 1, plan.copiesCompleted)
        assertEquals("copy 1 is untouched", listOf(1), plan.copiesUntouched)
        assertTrue("only copy 1 pages are resent", plan.toResend.all { it.copyIndex == 1 })
    }
}
