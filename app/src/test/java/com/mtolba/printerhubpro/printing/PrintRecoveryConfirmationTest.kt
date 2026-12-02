package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

class PrintRecoveryConfirmationTest {
    private fun target(id: String = "p", stale: Boolean = false, jammed: Boolean = false) = PrinterSnapshot(
        id, "Printer $id", reachable = true, operationalState = "IDLE",
        stateReasons = if (jammed) listOf("media-jam") else emptyList(),
        trays = listOf(ReportedTray("one", "Tray 1", levelPercent = 90)),
        snapshotAgeSeconds = if (stale) 100_000L else 0L
    )
    private fun plan(candidates: List<PrinterSnapshot>) = PrintRecoveryPlanner.plan(
        "job", JobNeeds(pages = 1),
        listOf(PrintRecoveryPlanner.UnitProgress(PrintRecoveryPlanner.UnitKey(0, 0, 0),
            PrintRecoveryPlanner.UnitState.NOT_STARTED, originJobId = "job")),
        "p", false, candidates, PrintRecoveryPlanner.Policy(allowAutoContinue = true)
    )

    @Test fun `stale original target cannot bypass its decision confirmation`() {
        val result = plan(listOf(target(stale = true)))
        assertEquals("p", result.targetPrinterId)
        assertFalse(result.autoContinueAllowed)
        assertTrue(result.needsUserApproval)
        assertTrue(result.reasons.any { it.code == "RECOVERY_TARGET_NEEDS_CONFIRMATION" })
    }

    @Test fun `stale replacement cannot bypass its decision confirmation`() {
        val result = plan(listOf(target(jammed = true), target("other", stale = true)))
        assertEquals("other", result.targetPrinterId)
        assertFalse(result.autoContinueAllowed)
        assertTrue(result.needsUserApproval)
    }

    @Test fun `fresh target with a clean plan retains the opt in path`() {
        val result = plan(listOf(target()))
        assertTrue(result.autoContinueAllowed)
        assertFalse(result.reasons.any { it.code == "RECOVERY_TARGET_NEEDS_CONFIRMATION" })
    }
}
