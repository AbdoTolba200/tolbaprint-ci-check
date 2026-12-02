package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

class PrintRecoveryRecordBindingTest {
    private fun unit(index: Int, owner: String? = "job") = PrintRecoveryPlanner.UnitProgress(
        PrintRecoveryPlanner.UnitKey(0, index, index), PrintRecoveryPlanner.UnitState.NOT_STARTED,
        originJobId = owner
    )
    private fun plan(progress: List<PrintRecoveryPlanner.UnitProgress>) = PrintRecoveryPlanner.plan(
        "job", JobNeeds(pages = 3), progress, "p", false,
        listOf(PrinterSnapshot("p", "Printer", reachable = true,
            trays = listOf(ReportedTray("one", "Tray 1", levelPercent = 90)))),
        PrintRecoveryPlanner.Policy(allowAutoContinue = true)
    )
    private fun assertBlocked(progress: List<PrintRecoveryPlanner.UnitProgress>) {
        val result = plan(progress)
        assertFalse(result.autoContinueAllowed)
        assertTrue(result.needsUserApproval)
        assertTrue(result.reasons.any { it.code == "RECOVERY_RECORD_INCOMPLETE" })
    }

    @Test fun `empty progress is not a complete job`() = assertBlocked(emptyList())
    @Test fun `omitted prefix is incomplete even if the remainder is contiguous`() =
        assertBlocked(listOf(unit(1), unit(2)))
    @Test fun `omitted suffix is incomplete even if the prefix is contiguous`() =
        assertBlocked(listOf(unit(0), unit(1)))
    @Test fun `records from another job cannot authorize recovery`() {
        val result = plan(listOf(unit(0, "other"), unit(1, "other"), unit(2, "other")))
        assertFalse(result.autoContinueAllowed)
        assertTrue(result.needsUserApproval)
        assertTrue(result.confirmed.isEmpty())
        assertTrue(result.toResend.isEmpty())
    }
    @Test fun `unbound records cannot authorize automatic recovery`() =
        assertBlocked(listOf(unit(0, null), unit(1, null), unit(2, null)))
    @Test fun `duplicate page identity with different sequence cannot hide a missing page`() =
        assertBlocked(listOf(unit(0), unit(1), unit(1).copy(key = PrintRecoveryPlanner.UnitKey(0, 1, 2))))
    @Test fun `complete record bound to this job retains the opted in path`() {
        val result = plan(listOf(unit(0), unit(1), unit(2)))
        assertTrue(result.autoContinueAllowed)
        assertFalse(result.needsUserApproval)
    }
}
