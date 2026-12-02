package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

class PrintRecoveryMissingJobTest {
    @Test fun `disappearing printer job is not proof the original stopped`() {
        val intake = PrintRecoveryPlanner.collectEvidence(1, 3, 0, 0, 0,
            PrintRecoveryPlanner.PrinterJobReport(PrintRecoveryPlanner.ReportedJobState.NOT_LISTED,
                originJobId = "job"), originJobId = "job")
        assertTrue(intake.originalMayStillBeRunning)
        val result = PrintRecoveryPlanner.plan("job", JobNeeds(pages = 3), intake.units,
            "original", intake.originalMayStillBeRunning,
            listOf(PrinterSnapshot("replacement", "Replacement", reachable = true,
                trays = listOf(ReportedTray("one", "Tray 1", levelPercent = 80)))),
            PrintRecoveryPlanner.Policy(allowAutoContinue = true))
        assertFalse(result.autoContinueAllowed)
        assertTrue(result.needsUserApproval)
        assertTrue(result.reasons.any { it.code == "ORIGINAL_UNCONFIRMED" })
    }
}
