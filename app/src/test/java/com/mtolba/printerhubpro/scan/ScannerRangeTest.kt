package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16/51: the XML cases this file used to parse are pinned in the engine now, one Rust test each -
 * a_range_published_identically_on_both_axes_renders_min_max_step, an_x_range_wider_than_y_is_intersected_down_to_y,
 * a_list_only_scanner_has_its_list_and_no_range. What stays here is the plan decision that consumes the
 * parsed range, on a capability value built by hand.
 */
class ScannerRangeTest {

    private fun capsWithRange(range: String, dpi: List<Int> = emptyList()) =
        ScannerCapabilityProbe.Capabilities(
            available = true,
            protocol = "eSCL/AirScan",
            sourceUrl = "http://10.0.0.9:80/eSCL/ScannerCapabilities",
            resolutionsDpi = dpi,
            colorModes = emptyList(),
            pageSizes = emptyList(),
            flatbed = false,
            adf = false,
            duplex = false,
            reason = "ScannerCapabilities response received",
            resolutionRange = range,
            platenResolutions = ScannerCapabilityProbe.SourceResolutions(dpi = dpi, range = range)
        )

    @Test
    fun `the planned dpi respects the published step`() {
        val caps = capsWithRange("150-600-150")
        val plan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 500), caps)
        assertTrue(plan is ScanBounds.Plan.Approved)
        val approved = plan as ScanBounds.Plan.Approved
        assertEquals(450, approved.dpi)
        assertEquals(500, approved.adjustedFrom)
    }

}
