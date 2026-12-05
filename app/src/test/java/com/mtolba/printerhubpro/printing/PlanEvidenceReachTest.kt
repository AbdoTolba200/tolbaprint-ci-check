package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 34.14: collectEvidence is on the plan path and what it finds reaches the plan.
 * Mutations: (a) in planFromJournal stop passing evidenceSources/evidenceGaps to plan, and the first two tests fail;
 * (b) make planFromJournal skip collectEvidence and build units itself, and the units/gap assertions fail;
 * (c) make recoveryPlanFor call plan() directly again, and the source guard fails.
 */
class PlanEvidenceReachTest {
    private fun printer(id: String) = PrinterSnapshot(
        printerId = id, displayName = "Printer $id", protocol = "IPP", reachable = true, operationalState = "IDLE",
        stateReasons = emptyList(),
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"), supportedMediaTypes = listOf("stationery"),
        supportsColor = true, supportsDuplex = true, queuedJobs = 0, stateSource = "ipp", capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private val progress = JobProgress(copies = 1, pagesPerCopy = 6, lastSubmittedUnit = 5, lastAcceptedUnit = 4, lastConfirmedUnit = 2)

    private fun plan(report: PrintRecoveryPlanner.PrinterJobReport? = null) = PrintRecoveryPlanner.planFromJournal(
        jobId = "k", needs = JobNeeds(pages = 6), progress = progress, originalPrinterId = "p1",
        candidates = listOf(printer("p1"), printer("p2")), nowMs = 1_000L, printerReport = report
    )

    @Test fun `journal-only evidence reaches the plan as sources, a gap and the audit`() {
        val direct = PrintRecoveryPlanner.collectEvidence(1, 6, 5, 4, 2, null, "k")
        assertTrue("fixture guard: the intake must have a gap", direct.gaps.isNotEmpty())
        val p = plan()
        assertEquals(listOf("journal"), p.evidenceSources)
        assertEquals(direct.gaps, p.evidenceGaps)
        assertTrue(p.audit.contains("evidenceSources=journal"))
        assertTrue(p.audit.contains("evidenceGap=" + direct.gaps.first()))
    }

    @Test fun `the collected units are the plan's units`() {
        val p = plan()
        assertEquals(2, p.confirmed.size)
        assertEquals(3, p.unknown.size)
        assertEquals(1, p.toResend.size)
        assertTrue("a unit in flight keeps the original unconfirmed", p.reasons.any { it.code == "ORIGINAL_UNCONFIRMED" })
    }

    @Test fun `a printer report adds its source and raises the confirmed units`() {
        val p = plan(PrintRecoveryPlanner.PrinterJobReport(
            PrintRecoveryPlanner.ReportedJobState.CANCELED, completedUnits = 4, reportedAtMs = 900L, originJobId = "k"))
        assertEquals(listOf("journal", "printer"), p.evidenceSources)
        assertEquals(4, p.confirmed.size)
    }

    @Test fun `recoveryPlanFor goes through planFromJournal`() {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
            "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load PrinterRepository.kt from ${File(".").absolutePath}", f)
        val text = f!!.readText()
        val s = text.indexOf("fun recoveryPlanFor(")
        assertTrue(s >= 0)
        val e = text.indexOf("\n    /**", s)
        val body = text.substring(s, e)
        assertTrue(body.contains("PrintRecoveryPlanner.planFromJournal("))
        assertTrue("no direct plan() call may bypass collection", !body.contains("PrintRecoveryPlanner.plan("))
    }
}
