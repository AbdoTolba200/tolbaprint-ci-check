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
        // Both sizes the document holds, so the printer is eligible and the mixed-size warning is
        // the thing under test rather than a rejection.
        supportedPaperSizes = "A4,A5"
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
        // The record stores page sizes in the canonical form the engine compares in, so "A4" is
        // stored as "a4". What matters is that the needs carry both sizes, not the spelling.
        assertEquals(listOf("a4", "a5"), recorded.pageSizes)
        assertEquals("landscape", recorded.orientation)

        val needs = recorded.toJobNeeds()
        assertNotNull("the record describes a plan", needs)
        assertEquals(listOf("a4", "a5"), needs!!.pageSizes)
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

    /**
     * 29.2, the spelling half. A stored page size reaches the needs in ONE form whichever spelling the
     * record holds, so a mixed document cannot read as a single size and one size cannot read as two.
     *
     * Mutation: delete `pageSizes = canonicalPageSizes(pageSizes)` from RecordedJobNeeds.toJobNeeds
     * and the upper-case record comes back as ["A4", "A5"], so the equality assertion goes red.
     */
    @Test
    fun aStoredPageSizeReachesTheNeedsInOneFormWhicheverSpellingWasStored() {
        val lower = RecordedJobNeeds(
            pages = 4, copies = 1, wantsDuplex = false, pageSizes = listOf("a4", "a5")
        ).toJobNeeds()!!
        val upper = RecordedJobNeeds(
            pages = 4, copies = 1, wantsDuplex = false, pageSizes = listOf("A4", "A5")
        ).toJobNeeds()!!
        val keyword = RecordedJobNeeds(
            pages = 4, copies = 1, wantsDuplex = false, pageSizes = listOf("iso_a4_210x297mm", "A5")
        ).toJobNeeds()!!

        assertEquals(listOf("a4", "a5"), lower.pageSizes)
        assertEquals(lower.pageSizes, upper.pageSizes)
        assertEquals(lower.pageSizes, keyword.pageSizes)
    }

    /**
     * The consequence, on the engine: a mixed document stored in upper case still reads as mixed.
     *
     * Mutation: the same line as above. With the raw list the engine sees ["A4", "A5"], which is two
     * distinct strings either way - so this one stays green on spelling alone; it goes red when
     * pageSizes is not carried at all, which is the pair of lines the row is about. It is here to
     * pin that canonicalisation did not swallow the second size.
     */
    @Test
    fun aMixedDocumentStoredInUpperCaseStillReachesTheEngineAsMixed() {
        val needs = RecordedJobNeeds(
            pages = 6, copies = 1, wantsDuplex = false, pageSizes = listOf("A4", "A5")
        ).toJobNeeds()!!
        val plan = PrintOrchestrator.plan(needs, listOf(PrintDecisionInputs.snapshot(printer(), 5_000L)))
        assertTrue(
            "the engine did not see two page sizes: ${plan.decision.warnings}",
            plan.decision.warnings.toString().contains("MIXED_PAGE_SIZES")
        )
    }
}
