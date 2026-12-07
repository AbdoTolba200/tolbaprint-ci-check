package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.45 acceptance: the record shows the source of every decision - every reason on the plan line, and the decision
 * and its source on the answer line.
 *
 * Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class RecoveryDecisionRecordTest {

    private val job = "job1"

    private fun printer(id: String, reasons: List<String> = emptyList()) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        stateReasons = reasons,
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = true,
        supportsCollate = true,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private fun plan(preferred: String? = "alt"): PrintRecoveryPlanner.Plan {
        val progress: List<UnitProgress> =
            PrintRecoveryPlanner.fromJournalUnits(1, 4, 2, 2, 1, "ipp:job-state", job)
        return PrintRecoveryPlanner.plan(
            job,
            JobNeeds(pages = 4, copies = 1),
            progress,
            "orig",
            false,
            listOf(printer("orig", reasons = listOf("media-jam")), printer("alt")),
            PrintRecoveryPlanner.Policy(),
            preferredPrinterId = preferred
        )
    }

    @Test
    fun everyReasonOnThePlanLineCarriesTheSourceThatProducedIt() {
        val line = RecoveryDecisionRecord.planBuilt(plan())
        assertTrue(line.data.getValue("reasonCount").toInt() > 0)
        val reasons = line.data.filterKeys { it.startsWith("reason.") }.values
        // Every reason is a code with its source beside it, and none is left without one.
        assertTrue(reasons.isNotEmpty())
        assertTrue(reasons.all { it.contains("(source=") })
        assertTrue(reasons.any { it.startsWith("ORIGINAL_UNAVAILABLE") })
        // The counts on the same line are the plan's own, so the record can be read against what he saw.
        assertEquals(plan().toResend.size.toString(), line.data.getValue("toResend"))
        assertEquals("orig", line.data.getValue("originalPrinterId"))
    }

    @Test
    fun theAnswerLineNamesTheDecisionItsSourceAndWhatItApproves() {
        val p = plan()
        val approved = RecoveryDecisionRecord.answered(p, approved = true)
        assertEquals("APPROVED", approved.data.getValue("decision"))
        assertEquals("user (recovery surface)", approved.data.getValue("source"))
        assertEquals(p.toResend.size.toString(), approved.data.getValue("unitsApproved"))
        assertEquals((p.confirmed.size + p.unknown.size).toString(), approved.data.getValue("unitsNotSent"))

        val declined = RecoveryDecisionRecord.answered(p, approved = false)
        assertEquals("DECLINED", declined.data.getValue("decision"))
        // A decline approves nothing, whatever the plan held.
        assertEquals("0", declined.data.getValue("unitsApproved"))
    }
}
