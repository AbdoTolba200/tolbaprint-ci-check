package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintOrchestrator
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import com.mtolba.printerhubpro.printing.ReportedTray
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.15 Auditability: every automatic decision can be explained and the evidence it was built
 * on can be recovered. Checks the plan's explanation, its record and the rejection reasons.
 * The database half (the record stored next to the job) is outside this JVM test.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row38_15AuditabilityTest {

    private val a4 = "iso_a4_210x297mm"
    private fun tray() = ReportedTray(id = "t1", name = "Tray 1", mediaSize = a4, levelPercent = 80, ready = true)
    private fun printer(id: String, color: Boolean?) = PrinterSnapshot(
        printerId = id, displayName = id, protocol = "IPP", reachable = true, operationalState = "IDLE",
        trays = listOf(tray()), supportedMediaSizes = listOf(a4), supportsColor = color, supportsDuplex = true
    )

    @Test
    fun theDecisionIsExplainedAndTheRecordNamesTheNeedsAndTheChoice() {
        val needs = JobNeeds(pages = 4, copies = 1, colorContent = true, mediaSize = a4)
        val plan = PrintOrchestrator.plan(needs, listOf(printer("color", true), printer("mono", false)))
        assertTrue("explanation is not empty", plan.explanation.isNotEmpty())
        assertTrue("record starts with the needs it was built from", plan.record.any { it.startsWith("plan: needs(") })
        assertTrue("record names the selection and the ranking", plan.record.any { it.startsWith("selection=") && it.contains("ranked=") })
        assertTrue("record names confidence", plan.record.any { it.startsWith("confidence=") })
    }

    @Test
    fun everyRejectionCarriesAReasonInTheUsersWords() {
        val needs = JobNeeds(pages = 4, copies = 1, colorContent = true, mediaSize = a4)
        val plan = PrintOrchestrator.plan(needs, listOf(printer("color", true), printer("mono", false)))
        val rejected = plan.decision.rejected
        assertTrue(rejected.isNotEmpty())
        assertTrue(rejected.all { it.blockers.isNotEmpty() && it.blockers.all { b -> b.textAr.isNotBlank() } })
    }
}
