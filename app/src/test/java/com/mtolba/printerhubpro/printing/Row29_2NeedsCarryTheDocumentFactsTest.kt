package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 29.2, through the production conversion rather than a hand-built JobNeeds.
 *
 * The conversion driven here is RecordedJobNeeds.toJobNeeds (PrintJobNeedsBuilder.kt:207), which is
 * exactly what the three production sites call: PrinterRepository.kt:669 (recoveryPlanFor), :3610
 * (recordedNeedsFor, from the journal) and :3627 (decodeRecordedNeeds, from a decision record). All
 * three are one-liners over this function, and PrinterRepository.kt is not touched.
 *
 * Why it is written this way: the row looked covered because Row29_2PageSizesAndOrientationTest
 * builds JobNeeds by hand and the engine answers correctly. The engine was never the broken part -
 * the adapter between the record and the engine was.
 *
 * What this does NOT cover: a real PrinterRepository and its journal. Seeding the private journal
 * needs a full journaled submission, so the conversion is driven directly; the three call sites are
 * named above so a reader can check the one-liners themselves.
 */
@RunWith(RobolectricTestRunner::class) // real org.json for the snapshot builder
@Config(sdk = [34])
class Row29_2NeedsCarryTheDocumentFactsTest {

    private fun setup() = PrintSetupState(orientation = PageOrientation.LANDSCAPE, copies = 2)

    private fun printer() = PrinterDevice(
        id = "p1",
        name = "HP LaserJet Pro",
        ip = "192.168.1.50",
        supportedPaperSizes = "A4"
    )

    /**
     * Mutation that must make it fail: delete `orientation = orientation` or
     * `pageSizes = pageSizes ?: emptyList()` from toJobNeeds. The record still holds both, so the
     * first two assertions stay green and the needs assertions go red - which is the whole point:
     * the loss was in the conversion, not in the record.
     */
    @Test
    fun theRecordedFactsReachTheNeedsTheEngineReads() {
        val recorded = PrintJobNeedsBuilder.record(
            setup(),
            DocumentFacts(totalPages = 6, pageSizes = listOf("A4", "A5"))
        )
        assertEquals(listOf("A4", "A5"), recorded.pageSizes)
        assertEquals("landscape", recorded.orientation)

        val needs = recorded.toJobNeeds()
        assertNotNull("the record describes a plan", needs)
        assertEquals(listOf("A4", "A5"), needs!!.pageSizes)
        assertEquals("landscape", needs.orientation)
    }

    /**
     * The half that decides the row: with the facts carried, the engine warns about mixed sizes.
     * Mutation: the same two lines. Without pageSizes the warning cannot fire, because the engine
     * only warns when the needs carry more than one distinct size (PrintDecisionEngine.kt:169).
     */
    @Test
    fun theEngineWarnsAboutMixedSizesBecauseTheFactsArrived() {
        val needs = PrintJobNeedsBuilder.record(
            setup(),
            DocumentFacts(totalPages = 6, pageSizes = listOf("A4", "A5"))
        ).toJobNeeds()!!
        val plan = PrintOrchestrator.plan(needs, listOf(PrintDecisionInputs.snapshot(printer(), 5_000L)))
        assertTrue(
            "the engine did not see two page sizes: ${plan.decision.warnings}",
            plan.decision.warnings.toString().contains("MIXED_PAGE_SIZES")
        )
    }
}
