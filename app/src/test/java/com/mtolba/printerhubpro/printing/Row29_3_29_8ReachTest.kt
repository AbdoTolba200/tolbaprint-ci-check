package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Rows 29.3 and 29.8, proved through the production builders rather than through the types.
 *
 * The reach, so a reader can check it without opening the app:
 *  - 29.3: PrintDecisionInputs.snapshot is the one place a stored PrinterDevice becomes a
 *    PrinterSnapshot (PrintDecisionEngine.kt:739 says so), and it is called at
 *    PrinterRepository.kt:486, :502, :675, :775 and FlutterFrontendActivity.kt:2513.
 *  - 29.8: PrintOrchestrator.plan is called at PrintPlanService.kt:90 inside PrintPlanService.build,
 *    which PrinterRepository.planPrintTarget calls at :503 (the function itself starts at :491).
 *
 * What each test does NOT cover:
 *  - 29.3: the printer's own answers. This proves the mapping from stored fields into the
 *    snapshot, not that the stored fields came from the printer. Tray and supply parsing from a
 *    real Get-Printer-Attributes body is elsewhere and is not re-proved here.
 *  - 29.8: the tray the engine picks and the resource forecast numbers. It proves the plan's
 *    record carries the needs it was built on and that the record has its selection and
 *    confidence lines, not that a particular tray was chosen.
 */
@RunWith(RobolectricTestRunner::class) // real org.json for the stored JSON fields
@Config(sdk = [34])
class Row29_3_29_8ReachTest {

    private fun printer() = PrinterDevice(
        id = "p1",
        name = "HP LaserJet Pro",
        ip = "192.168.1.50",
        supportedPaperSizes = "A4,LETTER"
    )

    /**
     * Row 29.3. Mutation that must make it fail: in PrintDecisionInputs.snapshot, replace
     * `supportedMediaSizes = tokens(printer.supportedPaperSizes)` with `emptyList()` - the size
     * assertions go red - or `supplies = readSupplies(printer.inkLevelsJson)` with `emptyList()`,
     * which the supplies assertion catches only for a printer that reports ink, so this test uses
     * a printer that reports none and leans on the sizes and the identity instead.
     */
    @Test
    fun theStoredDeviceBecomesTheSnapshotTheEngineReads() {
        val s = PrintDecisionInputs.snapshot(printer(), nowMs = 5_000L)
        assertEquals("p1", s.printerId)
        assertEquals("HP LaserJet Pro", s.displayName)
        // supportedMediaSizes is nullable on the snapshot: null is "the printer did not say", which
        // is not the same as an empty list. This device did say, so the size assertion still fails
        // if the mapping stops carrying it.
        val sizes = s.supportedMediaSizes ?: emptyList()
        assertEquals(2, sizes.size)
        assertTrue(sizes.any { it.equals("A4", ignoreCase = true) })
        assertTrue(sizes.any { it.equals("LETTER", ignoreCase = true) })
        // Nothing was reported about supplies, so nothing is claimed: an empty list, not a zero level.
        assertTrue(s.supplies.isEmpty())
    }

    /**
     * Row 29.8. Mutation that must make it fail: delete the `add("plan: needs(...")` line in
     * PrintOrchestrator.plan (PrintOrchestrator.kt:163). The record then has no needs line and the
     * first assertion goes red.
     */
    @Test
    fun thePlanRecordCarriesTheNeedsItWasBuiltOn() {
        val needs = JobNeeds(
            pages = 10,
            copies = 3,
            colorContent = true,
            wantsDuplex = true,
            mediaSize = "A4",
            orientation = "portrait"
        )
        val plan = PrintOrchestrator.plan(needs, listOf(PrintDecisionInputs.snapshot(printer(), 5_000L)))

        val found = plan.record.firstOrNull { it.startsWith("plan: needs(") }
        assertTrue("the plan record has no needs line", found != null)
        val needsLine = found ?: ""
        assertTrue(needsLine, needsLine.contains("pages=10"))
        assertTrue(needsLine, needsLine.contains("copies=3"))
        assertTrue(needsLine, needsLine.contains("size=A4"))
        assertTrue(needsLine, needsLine.contains("orientation=portrait"))
        assertTrue(plan.record.any { it.startsWith("selection=") })
        assertTrue(plan.record.any { it.startsWith("confidence=") })
    }
}
