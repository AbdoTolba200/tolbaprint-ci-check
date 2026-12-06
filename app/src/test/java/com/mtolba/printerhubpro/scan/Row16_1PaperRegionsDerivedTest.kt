package com.mtolba.printerhubpro.scan

import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 16.1: a paper size's region is the paper's own size at 1/300 inch (eSCL ThreeHundredthsOfInches).
 *
 * ScanPaperSizesTest pins A4 as 2480x3508, typed twice, so it would pass if the map and the test
 * were wrong together. These expected values are derived here from the standard paper sizes in
 * millimetres or inches, and none of them is copied from EslScanPlan.paperRegions.
 */
class Row16_1PaperRegionsDerivedTest {

    private fun fromMm(mm: Double): Int = (mm / 25.4 * 300.0).roundToInt()
    private fun fromInch(inch: Double): Int = (inch * 300.0).roundToInt()

    private fun assertRegion(key: String, width: Int, height: Int) {
        val region = EslScanPlan.paperRegions[key]
        assertEquals("$key is missing from paperRegions", true, region != null)
        assertEquals("$key width", width, region!!.width)
        assertEquals("$key height", height, region.height)
    }

    /**
     * Fails at the "A4" entry of EslScanPlan.paperRegions (EslScanPlan.kt:23-32) if either number is
     * wrong: A4 is 210 x 297 mm.
     */
    @Test
    fun `A4 is 210 by 297 mm at one three hundredth inch`() {
        assertRegion("A4", fromMm(210.0), fromMm(297.0))
    }

    /**
     * Fails at the matching entry if any other size in the map drifts from its standard dimensions:
     * ISO A and B sizes in mm, North American sizes in inches.
     */
    @Test
    fun `every other size in the map matches its standard dimensions`() {
        assertRegion("A3", fromMm(297.0), fromMm(420.0))
        assertRegion("A5", fromMm(148.0), fromMm(210.0))
        assertRegion("A6", fromMm(105.0), fromMm(148.0))
        assertRegion("B5", fromMm(176.0), fromMm(250.0))
        assertRegion("LETTER", fromInch(8.5), fromInch(11.0))
        assertRegion("LEGAL", fromInch(8.5), fromInch(14.0))
        assertRegion("TABLOID", fromInch(11.0), fromInch(17.0))
    }

    /**
     * Fails if a size is added to the map that this test does not know, so a new entry cannot ship
     * without a derived check. Fails at the map itself (EslScanPlan.kt:23).
     */
    @Test
    fun `the map holds only sizes this test derives`() {
        assertEquals(
            setOf("A3", "A4", "A5", "A6", "B5", "LETTER", "LEGAL", "TABLOID"),
            EslScanPlan.paperRegions.keys
        )
    }
}
