package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.flutter.RecoveryPlanPayload
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitProgress
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 50.45: the plan says which printer the job started on, so the surface can tell "continue here" from "continue
 * somewhere else" without guessing.
 *
 * Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class RecoveryPlanOriginalPrinterTest {

    private val job = "job1"

    private fun printer(id: String) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        stateReasons = emptyList(),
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

    private fun plan(
        original: String,
        preferred: String?,
        progress: List<UnitProgress> =
            PrintRecoveryPlanner.fromJournalUnits(1, 4, 2, 2, 2, "ipp:job-state", job)
    ) = PrintRecoveryPlanner.plan(
        job,
        JobNeeds(pages = 4, copies = 1),
        progress,
        original,
        false,
        listOf(printer("orig"), printer("alt")),
        PrintRecoveryPlanner.Policy(),
        preferredPrinterId = preferred
    )

    @Test
    fun thePlanKeepsTheOriginalPrinterWhileItTargetsAnother() {
        val p = plan(original = "orig", preferred = "alt")
        assertEquals("alt", p.targetPrinterId)
        // The two are separate facts: where it continues, and where it started.
        assertEquals("orig", p.originalPrinterId)
        assertEquals("orig", RecoveryPlanPayload.planMap(p)["originalPrinterId"])
    }

    @Test
    fun anOriginalTheCallerDidNotNameIsNotFilledInFromTheTarget() {
        val p = plan(original = "", preferred = "alt")
        assertEquals("", p.originalPrinterId)
        // Empty stays empty across the bridge: the surface must not read it as "another printer".
        assertEquals("", RecoveryPlanPayload.planMap(p)["originalPrinterId"])
    }
}
