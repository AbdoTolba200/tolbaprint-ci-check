package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.45: when the user names a printer, only that printer may be targeted, and the original's own failure stays in
 * the reasons beside the refusal instead of being dropped with it.
 *
 * Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class RecoveryPlannerPreferredTargetTest {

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

    private fun units(copies: Int, pages: Int, submitted: Int, accepted: Int, confirmed: Int) =
        PrintRecoveryPlanner.fromJournalUnits(copies, pages, submitted, accepted, confirmed, "ipp:job-state", job)

    private fun plan(
        candidates: List<PrinterSnapshot>,
        preferred: String?,
        needs: JobNeeds = JobNeeds(pages = 4, copies = 1),
        progress: List<UnitProgress> = units(1, 4, 2, 2, 2)
    ) = PrintRecoveryPlanner.plan(
        job,
        needs,
        progress,
        "orig",
        false,
        candidates,
        PrintRecoveryPlanner.Policy(),
        preferredPrinterId = preferred
    )

    @Test
    fun theOriginalFailureStaysInTheReasonsWhenHePicksAnotherPrinter() {
        val p = plan(listOf(printer("orig", reasons = listOf("media-jam")), printer("alt")), preferred = "alt")
        assertEquals("alt", p.targetPrinterId)
        assertTrue(p.reasons.any { it.code == "ORIGINAL_UNAVAILABLE" })
        assertTrue(p.reasons.any { it.code == "ALTERNATIVE_CHOSEN" })
    }

    @Test
    fun aPrinterThatCouldStillPrintIsNotTargetedOnceHePicksAnother() {
        val p = plan(listOf(printer("orig"), printer("alt")), preferred = "alt")
        assertEquals("alt", p.targetPrinterId)
        // Nothing failed at the original, so there is nothing to say about it.
        assertFalse(p.reasons.any { it.code == "ORIGINAL_UNAVAILABLE" })
    }

    @Test
    fun pickingTheOriginalKeepsItAsTheTarget() {
        val p = plan(listOf(printer("orig"), printer("alt")), preferred = "orig")
        assertEquals("orig", p.targetPrinterId)
    }

    @Test
    fun aPickThatCannotBeUsedLeavesNoTargetAndKeepsBothFacts() {
        val p = plan(listOf(printer("orig", reasons = listOf("media-jam")), printer("alt")), preferred = "gone")
        assertNull(p.targetPrinterId)
        assertTrue(p.reasons.any { it.code == "ORIGINAL_UNAVAILABLE" })
        assertTrue(p.reasons.any { it.code == "NO_ALTERNATIVE" })
        assertFalse(p.reasons.any { it.code == "ALTERNATIVE_CHOSEN" })
        // And no silent substitution: the other candidate is never named, chosen or rejected, in the record.
        assertFalse(p.reasons.any { it.code.contains("alt") })
    }

    @Test
    fun noPickBehavesExactlyAsBefore() {
        val p = plan(listOf(printer("orig"), printer("alt")), preferred = null)
        assertEquals("orig", p.targetPrinterId)
    }
}
