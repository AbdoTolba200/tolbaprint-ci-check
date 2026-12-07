package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import com.mtolba.printerhubpro.printing.ReportedTray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.12, full sentence: "Alternative Printer: test continuing the job on a printer of a
 * different model or make, with a settings compatibility check."
 *
 * The planner has no model or make field. "Different make" is modelled as a different printerId and
 * displayName, which is all the planner can see. The compatibility check is asserted through the
 * mismatch list and its reason codes. Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). Not covered: a real
 * second printer of another make.
 */
class Row38_12AlternativePrinterTest {
    private val a4 = "iso_a4_210x297mm"
    private fun printer(id: String, name: String, jam: Boolean = false, color: Boolean? = true, duplex: Boolean? = true) =
        PrinterSnapshot(
            printerId = id, displayName = name, protocol = "IPP", reachable = true, operationalState = "IDLE",
            stateReasons = if (jam) listOf("media-jam") else emptyList(),
            trays = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaSize = a4, levelPercent = 80, ready = true)),
            supportedMediaSizes = listOf(a4), supportsColor = color, supportsDuplex = duplex, queuedJobs = 0
        )
    private val job = "job-alt"
    private val unit = PrintRecoveryPlanner.UnitProgress(
        key = PrintRecoveryPlanner.UnitKey(0, 0, 0),
        state = PrintRecoveryPlanner.UnitState.NOT_STARTED, originJobId = job
    )
    private fun plan(needs: JobNeeds, alt: PrinterSnapshot) = PrintRecoveryPlanner.plan(
        jobId = job, needs = needs, progress = listOf(unit), originalPrinterId = "p1",
        originalMayStillBeRunning = false,
        candidates = listOf(printer("p1", "BrandA 100", jam = true), alt)
    )

    @Test fun `a compatible printer of another make is chosen and the choice is recorded`() {
        val p = plan(JobNeeds(pages = 1, mediaSize = a4), printer("p2", "BrandB 200"))
        assertEquals("p2", p.targetPrinterId)
        assertTrue(p.reasons.any { it.code == "ALTERNATIVE_CHOSEN" })
        assertTrue(p.mismatches.isEmpty())
    }

    @Test fun `a setting the other make cannot confirm is named and stops automatic continuation`() {
        val p = plan(JobNeeds(pages = 1, mediaSize = a4, colorContent = true), printer("p2", "BrandB 200", color = null))
        assertEquals("p2", p.targetPrinterId)
        assertTrue(p.mismatches.any { it.setting == "color" && it.material })
        assertTrue(p.reasons.any { it.code == "SETTING_MISMATCH_COLOR" })
        assertTrue(p.needsUserApproval)
        assertFalse(p.autoContinueAllowed)
    }

    @Test fun `a printer that cannot take the paper is rejected by name`() {
        val alt = printer("p2", "BrandB 200").copy(supportedMediaSizes = listOf("iso_a3_297x420mm"))
        val p = plan(JobNeeds(pages = 1, mediaSize = a4), alt)
        assertNull(p.targetPrinterId)
        assertTrue(p.reasons.any { it.code == "ALTERNATIVE_REJECTED_p2" })
    }
}
