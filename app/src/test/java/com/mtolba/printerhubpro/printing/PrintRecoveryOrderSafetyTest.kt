package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

class PrintRecoveryOrderSafetyTest {
    private fun unit(index: Int, state: PrintRecoveryPlanner.UnitState) = PrintRecoveryPlanner.UnitProgress(
        PrintRecoveryPlanner.UnitKey(0, index, index), state, "page-report", 1000L, originJobId = "job"
    )
    private fun plan(progress: List<PrintRecoveryPlanner.UnitProgress>) = PrintRecoveryPlanner.plan(
        jobId = "job", needs = JobNeeds(pages = 3), progress = progress,
        originalPrinterId = "p", originalMayStillBeRunning = false,
        candidates = listOf(PrinterSnapshot("p", "Printer", reachable = true,
            trays = listOf(ReportedTray("one", "Tray 1", levelPercent = 90)))),
        policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true), nowMs = 1100L
    )

    @Test fun `a noncontiguous remainder blocks automatic continuation even under opt in`() {
        val result = plan(listOf(unit(0, PrintRecoveryPlanner.UnitState.NOT_STARTED),
            unit(1, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(2, PrintRecoveryPlanner.UnitState.NOT_STARTED)))
        assertFalse(result.orderPreserved)
        assertFalse(result.autoContinueAllowed)
        assertTrue(result.needsUserApproval)
        assertTrue(result.reasons.any { it.code == "RECOVERY_ORDER_UNCERTAIN" })
        assertEquals(listOf(0, 2), result.toResend.map { it.sequenceIndex })
        assertEquals(listOf(1), result.confirmed.map { it.sequenceIndex })
    }

    @Test fun `a contiguous clean remainder still permits the opted in path`() {
        val result = plan(listOf(unit(0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(1, PrintRecoveryPlanner.UnitState.NOT_STARTED),
            unit(2, PrintRecoveryPlanner.UnitState.NOT_STARTED)))
        assertTrue(result.orderPreserved)
        assertTrue(result.autoContinueAllowed)
        assertFalse(result.reasons.any { it.code == "RECOVERY_ORDER_UNCERTAIN" })
    }
}
