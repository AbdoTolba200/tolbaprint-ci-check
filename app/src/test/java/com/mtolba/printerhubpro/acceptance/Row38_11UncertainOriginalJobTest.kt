package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import com.mtolba.printerhubpro.printing.ReportedTray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.11, full sentence: "Uncertain Original Job: test losing the connection after the printer
 * accepted the job, and make sure the whole job is not sent again."
 *
 * The test models the lost connection as: every unit is ACCEPTED (the printer took it), the app could
 * not confirm the original stopped. It asserts nothing is in toResend, that the units are reported as
 * unknown, that a duplicate risk is raised, and that even a user who enabled auto-continue is not
 * auto-continued.
 *
 * Not covered: the live status query before classification (row 34.24 says none was found), and a
 * real dropped connection. Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). Row stays partial for those.
 */
class Row38_11UncertainOriginalJobTest {
    private val a4 = "iso_a4_210x297mm"
    private fun printer(id: String) = PrinterSnapshot(
        printerId = id, displayName = id, protocol = "IPP", reachable = true, operationalState = "IDLE",
        trays = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaSize = a4, levelPercent = 80, ready = true)),
        supportedMediaSizes = listOf(a4), supportsColor = true, supportsDuplex = true, queuedJobs = 0
    )
    private val job = "job-lost"
    private fun accepted(seq: Int) = PrintRecoveryPlanner.UnitProgress(
        key = PrintRecoveryPlanner.UnitKey(0, seq, seq),
        state = PrintRecoveryPlanner.UnitState.ACCEPTED,
        evidence = "ipp-job-state", updatedAtMs = 0L, originJobId = job
    )
    private fun plan(policy: PrintRecoveryPlanner.Policy) = PrintRecoveryPlanner.plan(
        jobId = job, needs = JobNeeds(pages = 3, mediaSize = a4),
        progress = listOf(accepted(0), accepted(1), accepted(2)),
        originalPrinterId = "p1", originalMayStillBeRunning = true,
        candidates = listOf(printer("p1"), printer("p2")), policy = policy
    )

    @Test fun `after a lost connection the accepted job is not resent and nothing continues automatically`() {
        val p = plan(PrintRecoveryPlanner.Policy())
        assertTrue("no unit may be resent", p.toResend.isEmpty())
        assertEquals(3, p.unknown.size)
        assertTrue(p.duplicateRisk)
        assertTrue(p.needsUserApproval)
        assertFalse(p.autoContinueAllowed)
        assertTrue(p.reasons.any { it.code == "ORIGINAL_UNCONFIRMED" })
        assertTrue(p.reasons.any { it.code == "UNKNOWN_UNITS" })
    }

    @Test fun `even with auto continue turned on the uncertain job is not continued`() {
        val p = plan(PrintRecoveryPlanner.Policy(allowAutoContinue = true))
        assertTrue(p.toResend.isEmpty())
        assertFalse(p.autoContinueAllowed)
        assertTrue(p.needsUserApproval)
    }
}
