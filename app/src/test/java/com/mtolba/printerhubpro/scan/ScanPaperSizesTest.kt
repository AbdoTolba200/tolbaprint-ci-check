package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §16.1: a scanner is asked for the paper it is actually loading, not only A4/A5/Letter/Legal.
 * Every size here is refused by the old map before the scan starts.
 */
class ScanPaperSizesTest {

    @Test
    fun `the a series is complete from a6 to a3`() {
        val a3 = EslScanPlan.paperRegions.getValue("A3")
        val a6 = EslScanPlan.paperRegions.getValue("A6")
        assertTrue(a3.width < a3.height)
        assertTrue(a6.width < a6.height)
        assertEquals(3508, a3.width)
        assertEquals(4961, a3.height)
        assertEquals(1240, a6.width)
        assertEquals(1748, a6.height)
    }

    @Test
    fun `b5 and the north american sizes are known`() {
        assertTrue(EslScanPlan.paperRegions.containsKey("B5"))
        assertEquals(3300, EslScanPlan.paperRegions.getValue("TABLOID").width)
        assertEquals(5100, EslScanPlan.paperRegions.getValue("TABLOID").height)
    }

    @Test
    fun `a3 is planned when the scanner advertises a big enough area`() {
        val caps = ScannerCapabilityProbe.Capabilities(
            available = true,
            protocol = "escl",
            sourceUrl = "http://192.168.1.20:80",
            resolutionsDpi = listOf(300),
            colorModes = listOf("RGB24"),
            pageSizes = listOf("iso_a3_297x420mm"),
            flatbed = true,
            adf = false,
            duplex = false,
            reason = "",
            colorModeTokens = listOf("RGB24"),
            supportedFormats = listOf("application/pdf"),
            platenMaxWidth = 3600,
            platenMaxHeight = 5100
        )
        val plan = EslScanPlan.plan(
            EslScanPlan.Request(paperSize = "A3", resolutionDpi = 300),
            caps
        )
        assertTrue(plan is EslScanPlan.Plan.Ready)
        assertEquals("Platen", (plan as EslScanPlan.Plan.Ready).source)
    }

    @Test
    fun `a size the map does not know is still refused with a reason`() {
        val plan = EslScanPlan.plan(EslScanPlan.Request(paperSize = "A0"), null)
        assertEquals("PAPER_SIZE_UNKNOWN", (plan as EslScanPlan.Plan.Refused).reason)
    }

    @Test
    fun `a4 keeps the exact region the old map had`() {
        val a4 = EslScanPlan.paperRegions.getValue("A4")
        assertEquals(2480, a4.width)
        assertEquals(3508, a4.height)
    }
}
