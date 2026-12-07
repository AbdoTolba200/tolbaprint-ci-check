package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16a7: the resolutions a scanner publishes belong to an input source, and the range it publishes is
 * only real where both axes agree. These tests pin both, plus the refusal that follows when the axes
 * agree on nothing.
 *
 * 16/51: the XML-to-values half of every case below now runs in the engine
 * (native/printer_core/src/escl.rs). The values each case asserted are pinned there, one Rust test per
 * XML shape, and this file starts from those values as [ScannerCapabilityProbe.Capabilities] values.
 * What stays here is the half that is Kotlin's: `resolutionsFor` and the plan that consumes it. The
 * Rust test that pins each source of these numbers is named beside the case.
 */
class ScannerSourceRangeTest {

    private fun caps(
        platen: ScannerCapabilityProbe.SourceResolutions = ScannerCapabilityProbe.SourceResolutions(),
        adf: ScannerCapabilityProbe.SourceResolutions = ScannerCapabilityProbe.SourceResolutions(),
        adfDuplex: ScannerCapabilityProbe.SourceResolutions = ScannerCapabilityProbe.SourceResolutions(),
        documentRange: String = "",
        documentDpi: List<Int> = emptyList()
    ) = ScannerCapabilityProbe.Capabilities(
        available = true,
        protocol = "eSCL/AirScan",
        sourceUrl = "http://10.0.0.9:80/eSCL/ScannerCapabilities",
        resolutionsDpi = documentDpi,
        colorModes = emptyList(),
        pageSizes = emptyList(),
        flatbed = false,
        adf = false,
        duplex = false,
        reason = "ScannerCapabilities response received",
        resolutionRange = documentRange,
        platenResolutions = platen,
        adfResolutions = adf,
        adfDuplexResolutions = adfDuplex
    )

    @Test
    fun `unequal steps offer only the values both axes publish`() {
        // X 100..600 by 100 against Y 150..600 by 150 share 300 and 600, not 150 or 450.
        // Engine: a_range_is_built_from_the_values_both_axes_offer
        val caps = caps(platen = ScannerCapabilityProbe.SourceResolutions(range = "300-600-300"))
        val offered = ScanBounds.parseResolutionRange(caps.platenResolutions.range)
        assertEquals(listOf(300, 600), offered!!.values())
    }

    @Test
    fun `an empty overlap is a refusal, not an unconstrained range`() {
        // Engine: axes_that_share_no_value_answer_none_rather_than_a_range
        val caps = caps(platen = ScannerCapabilityProbe.SourceResolutions(range = ScanBounds.RANGE_NONE))
        assertEquals(ScanBounds.RANGE_NONE, caps.platenResolutions.range)
        val plan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 300), caps)
        assertTrue(plan is ScanBounds.Plan.Refused)
        assertEquals("DPI_NOT_OFFERED_FOR_REGION", (plan as ScanBounds.Plan.Refused).reason)
    }

    @Test
    fun `two progressions intersect on a coarser progression`() {
        // X 100, 200, 300 against Y 100, 300: shared 100 and 300, a step of 200.
        // Engine: two_progressions_intersect_on_a_coarser_progression
        val caps = caps(platen = ScannerCapabilityProbe.SourceResolutions(range = "100-300-200"))
        assertEquals("100-300-200", caps.platenResolutions.range)
        assertEquals(listOf(100, 300), ScanBounds.parseResolutionRange(caps.platenResolutions.range)!!.values())
    }

    @Test(timeout = 2_000)
    fun `an absurd published maximum cannot exhaust memory`() {
        // A LAN device can publish anything. The engine bounds the walk at MAX_PUBLISHED_DPI:
        // an_absurd_maximum_on_both_axes_still_answers_the_shared_values. What is left here is that the
        // rendered range stays parseable and inside the clamp on this side too.
        val caps = caps(platen = ScannerCapabilityProbe.SourceResolutions(range = "300-9600-300"))
        val values = ScanBounds.parseResolutionRange(caps.platenResolutions.range)!!.values()
        assertTrue(values.isNotEmpty())
        assertEquals(300, values.first())
        assertTrue(values.last() <= ScanBounds.MAX_PUBLISHED_DPI)
    }

    @Test
    fun `a duplex job reads the duplexer's own block when it publishes one`() {
        // Engine: a_duplexer_publishes_its_own_block_and_it_is_kept_apart
        val caps = caps(
            adf = ScannerCapabilityProbe.SourceResolutions(range = "150-600-150"),
            adfDuplex = ScannerCapabilityProbe.SourceResolutions(range = "300-600-300")
        )
        assertEquals("150-600-150", caps.resolutionsFor(true, duplex = false).range)
        assertEquals("300-600-300", caps.resolutionsFor(true, duplex = true).range)
        val plan = EslScanPlan.plannedScan(
            EslScanPlan.Request(resolutionDpi = 200, useAdf = true, duplex = true),
            caps
        )
        assertEquals(300, (plan as ScanBounds.Plan.Approved).dpi)
    }

    @Test
    fun `a discrete list and a range can both be published, and the list wins`() {
        // Engine: a_discrete_list_and_a_range_can_both_be_published
        val caps = caps(
            platen = ScannerCapabilityProbe.SourceResolutions(dpi = listOf(300, 600), range = "150-600-150")
        )
        assertEquals(listOf(300, 600), caps.platenResolutions.dpi)
        assertEquals("150-600-150", caps.platenResolutions.range)
        val plan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 200), caps)
        val approved = plan as ScanBounds.Plan.Approved
        assertEquals(300, approved.dpi)
        assertEquals(200, approved.adjustedFrom)
    }

    @Test
    fun `an x-only range is used as published`() {
        // Engine: an_x_only_range_is_used_as_published
        val caps = caps(platen = ScannerCapabilityProbe.SourceResolutions(range = "75-600-75"))
        assertEquals("75-600-75", caps.platenResolutions.range)
    }

    @Test
    fun `a y-only range is used as published`() {
        // Step 150 from 150 to 300 offers 150 and 300, and the rendered range says so.
        // Engine: a_y_only_range_is_used_as_published
        val caps = caps(adf = ScannerCapabilityProbe.SourceResolutions(range = "150-300-150"))
        assertEquals("150-300-150", caps.adfResolutions.range)
        assertEquals(listOf(150, 300), ScanBounds.parseResolutionRange(caps.adfResolutions.range)!!.values())
    }

    @Test
    fun `the platen and the feeder are read separately`() {
        // Engine: the_platen_and_the_feeder_are_read_separately
        val caps = caps(
            platen = ScannerCapabilityProbe.SourceResolutions(range = "150-600-150"),
            adf = ScannerCapabilityProbe.SourceResolutions(range = "300-600-300")
        )
        assertEquals("150-600-150", caps.resolutionsFor(false).range)
        assertEquals("300-600-300", caps.resolutionsFor(true).range)
        val platenPlan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 200), caps)
        assertEquals(150, (platenPlan as ScanBounds.Plan.Approved).dpi)
        val adfPlan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 200, useAdf = true), caps)
        assertEquals(300, (adfPlan as ScanBounds.Plan.Approved).dpi)
    }

    @Test
    fun `a scanner with no per-source block falls back to the document values`() {
        // Engine: a_scanner_with_no_per_source_block_keeps_the_document_values
        val caps = caps(documentRange = "150-600-150")
        assertEquals("150-600-150", caps.resolutionsFor(true).range)
        assertEquals("150-600-150", caps.resolutionsFor(false).range)
    }

    @Test
    fun `a scanner that publishes no resolution at all keeps the common values`() {
        // No range and no list is "nothing published", which must NOT become a refusal.
        // Engine: a_scanner_that_publishes_no_resolution_at_all_has_no_source_values
        val caps = caps()
        assertTrue(caps.resolutionsFor(false).isEmpty)
        val plan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 300), caps)
        assertEquals(300, (plan as ScanBounds.Plan.Approved).dpi)
    }
}
