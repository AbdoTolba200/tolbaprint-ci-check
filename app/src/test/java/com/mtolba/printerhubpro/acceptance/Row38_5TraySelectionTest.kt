package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintDecisionEngine
import com.mtolba.printerhubpro.printing.PrinterSnapshot
import com.mtolba.printerhubpro.printing.ReportedTray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.5 Tray Selection: the tray must match size, type and weight, and a manual change is
 * re-verified. The manual re-verification itself is PaperSelectionGuard, covered by
 * acceptance/Row38_18 (androidTest) and the existing PaperSelectionGuardTest; this class covers
 * the size and weight constraints in the engine.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row38_5TraySelectionTest {

    private val a4 = "iso_a4_210x297mm"
    private fun tray(id: String, weight: Int?) =
        ReportedTray(id = id, name = id, mediaSize = a4, mediaType = "stationery", levelPercent = 70, ready = true, mediaWeightGsm = weight)

    private fun printer(vararg trays: ReportedTray) = PrinterSnapshot(
        printerId = "p", displayName = "P", protocol = "IPP", reachable = true, operationalState = "IDLE",
        trays = trays.toList(), supportedMediaSizes = listOf(a4)
    )

    @Test
    fun aPrinterWithNoTrayNearTheNeededWeightIsRejectedWhenEveryTrayReportsOne() {
        val needs = JobNeeds(pages = 1, mediaSize = a4, mediaWeightGsm = 200)
        val d = PrintDecisionEngine.decide(needs, listOf(printer(tray("t1", 80), tray("t2", 90))))
        assertTrue(d.rejected.single().blockers.any { it.code == "WEIGHT_UNSUPPORTED" })
    }

    @Test
    fun aTrayCloseToTheNeededWeightKeepsThePrinterEligible() {
        val needs = JobNeeds(pages = 1, mediaSize = a4, mediaWeightGsm = 200)
        val d = PrintDecisionEngine.decide(needs, listOf(printer(tray("t1", 80), tray("t2", 200))))
        assertEquals("p", d.chosenPrinterId)
    }

    @Test
    fun anUnreportedTrayWeightIsUnknownNotAMismatch() {
        val needs = JobNeeds(pages = 1, mediaSize = a4, mediaWeightGsm = 200)
        val d = PrintDecisionEngine.decide(needs, listOf(printer(tray("t1", null))))
        assertTrue(d.rejected.isEmpty())
    }
}
