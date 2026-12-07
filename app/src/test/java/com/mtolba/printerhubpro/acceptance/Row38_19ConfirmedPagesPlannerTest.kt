package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitKey
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitProgress
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitState
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec row 38.19, JVM half (runs in :app:testDebugUnitTest, no device). Moved here from
 * androidTest because PrinterSnapshot has an `internal` constructor, which is visible to the
 * unit-test source set of the same module. The hardware half stays in
 * Row38_19FaultConfirmedPagesTest (androidTest, @Ignore).
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row38_19ConfirmedPagesPlannerTest {

    private val job = "acc3819job"

    private fun unit(page: Int, state: UnitState) = UnitProgress(
        key = UnitKey(copyIndex = 0, pageIndex = page, sequenceIndex = page),
        state = state,
        evidence = "acceptance-test",
        updatedAtMs = 1_000L,
        originJobId = job
    )

    @Test
    fun confirmedPagesAreNeverInTheResendSet() {
        val progress = listOf(
            unit(0, UnitState.CONFIRMED),
            unit(1, UnitState.CONFIRMED),
            unit(2, UnitState.CONFIRMED),
            unit(3, UnitState.SUBMITTED),
            unit(4, UnitState.SUBMITTED),
            unit(5, UnitState.NOT_STARTED)
        )
        val printer = PrinterSnapshot(printerId = "p1", displayName = "P1", reachable = true)
        val plan = PrintRecoveryPlanner.plan(
            jobId = job,
            needs = JobNeeds(pages = 6, copies = 1),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer),
            policy = PrintRecoveryPlanner.Policy(),
            nowMs = 2_000L
        )

        assertEquals(listOf(0, 1, 2), plan.confirmed.map { it.sequenceIndex })
        assertEquals("only the never-sent page is safe to resend", listOf(5), plan.toResend.map { it.sequenceIndex })
        assertTrue("no confirmed page is ever resent", plan.toResend.none { it in plan.confirmed })
        assertEquals("submitted-but-unconfirmed pages are tracked as unknown", listOf(3, 4), plan.unknown.map { it.sequenceIndex })
        assertTrue("unconfirmed pages mean duplicate risk is reported", plan.duplicateRisk)
        assertTrue("the decision stays with the user while anything is unconfirmed", plan.needsUserApproval)
    }
}
