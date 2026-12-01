package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16a7: the resolutions a scanner publishes belong to an input source, and the range it publishes is
 * only real where both axes agree. These tests pin both, plus the refusal that follows when the axes
 * agree on nothing.
 */
class ScannerSourceRangeTest {

    private fun capsFor(xml: String) =
        ScannerCapabilityProbe.parse(xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities")

    private fun rangeBlock(source: String, xMin: Int, xMax: Int, xStep: Int, yMin: Int, yMax: Int, yStep: Int) = """
        <scan:$source>
          <scan:SupportedResolutions>
            <scan:ResolutionRange>
              <scan:XResolutionRange><scan:Min>$xMin</scan:Min><scan:Max>$xMax</scan:Max><scan:Step>$xStep</scan:Step></scan:XResolutionRange>
              <scan:YResolutionRange><scan:Min>$yMin</scan:Min><scan:Max>$yMax</scan:Max><scan:Step>$yStep</scan:Step></scan:YResolutionRange>
            </scan:ResolutionRange>
          </scan:SupportedResolutions>
        </scan:$source>
    """.trimIndent()

    private fun capsWith(vararg blocks: String) =
        capsFor("<scan:ScannerCapabilities>\n" + blocks.joinToString("\n") + "\n</scan:ScannerCapabilities>")

    @Test
    fun `unequal steps offer only the values both axes publish`() {
        // X offers 100..600 by 100, Y offers 150..600 by 150. They share 300 and 600, not 150 or 450.
        val caps = capsWith(rangeBlock("PlatenInputCaps", 100, 600, 100, 150, 600, 150))
        val offered = ScanBounds.parseResolutionRange(caps.platenResolutions.range)
        assertEquals(listOf(300, 600), offered!!.values())
    }

    @Test
    fun `an empty overlap is a refusal, not an unconstrained range`() {
        val caps = capsWith(rangeBlock("PlatenInputCaps", 100, 200, 100, 150, 190, 10))
        assertEquals(ScanBounds.RANGE_NONE, caps.platenResolutions.range)
        val plan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 300), caps)
        assertTrue(plan is ScanBounds.Plan.Refused)
        assertEquals("DPI_NOT_OFFERED_FOR_REGION", (plan as ScanBounds.Plan.Refused).reason)
    }

    @Test
    fun `two progressions intersect on a coarser progression`() {
        // X offers 100, 200, 300; Y offers 100, 300. The shared values are 100 and 300, a step of 200.
        val caps = capsWith(rangeBlock("PlatenInputCaps", 100, 300, 100, 100, 300, 200))
        assertEquals("100-300-200", caps.platenResolutions.range)
        assertEquals(listOf(100, 300), ScanBounds.parseResolutionRange(caps.platenResolutions.range)!!.values())
    }

    @Test(timeout = 2_000)
    fun `an absurd published maximum cannot exhaust memory`() {
        // A LAN device can publish anything. The walk is bounded by MAX_PUBLISHED_DPI, so this returns
        // immediately instead of allocating two billion integers.
        val caps = capsWith(rangeBlock("PlatenInputCaps", 100, 2_000_000_000, 100, 150, 2_000_000_000, 150))
        val values = ScanBounds.parseResolutionRange(caps.platenResolutions.range)!!.values()
        assertTrue(values.isNotEmpty())
        assertEquals(300, values.first())
        assertTrue(values.last() <= ScanBounds.MAX_PUBLISHED_DPI)
    }

    @Test
    fun `a duplex job reads the duplexer's own block when it publishes one`() {
        val caps = capsWith(
            rangeBlock("AdfSimplexInputCaps", 150, 600, 150, 150, 600, 150),
            rangeBlock("AdfDuplexInputCaps", 300, 600, 300, 300, 600, 300)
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
        val caps = capsWith("""
            <scan:PlatenInputCaps>
              <scan:SupportedResolutions>
                <scan:DiscreteResolutions>
                  <scan:DiscreteResolution><scan:XResolution>300</scan:XResolution><scan:YResolution>300</scan:YResolution></scan:DiscreteResolution>
                  <scan:DiscreteResolution><scan:XResolution>600</scan:XResolution><scan:YResolution>600</scan:YResolution></scan:DiscreteResolution>
                </scan:DiscreteResolutions>
                <scan:ResolutionRange>
                  <scan:XResolutionRange><scan:Min>150</scan:Min><scan:Max>600</scan:Max><scan:Step>150</scan:Step></scan:XResolutionRange>
                  <scan:YResolutionRange><scan:Min>150</scan:Min><scan:Max>600</scan:Max><scan:Step>150</scan:Step></scan:YResolutionRange>
                </scan:ResolutionRange>
              </scan:SupportedResolutions>
            </scan:PlatenInputCaps>
        """.trimIndent())
        assertEquals(listOf(300, 600), caps.platenResolutions.dpi)
        assertEquals("150-600-150", caps.platenResolutions.range)
        val plan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 200), caps)
        val approved = plan as ScanBounds.Plan.Approved
        assertEquals(300, approved.dpi)
        assertEquals(200, approved.adjustedFrom)
    }

    @Test
    fun `an x-only range is used as published`() {
        val caps = capsWith("""
            <scan:PlatenInputCaps>
              <scan:ResolutionRange>
                <scan:XResolutionRange><scan:Min>75</scan:Min><scan:Max>600</scan:Max><scan:Step>75</scan:Step></scan:XResolutionRange>
              </scan:ResolutionRange>
            </scan:PlatenInputCaps>
        """.trimIndent())
        assertEquals("75-600-75", caps.platenResolutions.range)
    }

    @Test
    fun `a y-only range is used as published`() {
        val caps = capsWith("""
            <scan:AdfSimplexInputCaps>
              <scan:ResolutionRange>
                <scan:YResolutionRange><scan:Min>150</scan:Min><scan:Max>300</scan:Max><scan:Step>150</scan:Step></scan:YResolutionRange>
              </scan:ResolutionRange>
            </scan:AdfSimplexInputCaps>
        """.trimIndent())
        // Step 150 from 150 to 300 offers 150 and 300, and the rendered range says so.
        assertEquals("150-300-150", caps.adfResolutions.range)
        assertEquals(listOf(150, 300), ScanBounds.parseResolutionRange(caps.adfResolutions.range)!!.values())
    }

    @Test
    fun `the platen and the feeder are read separately`() {
        val caps = capsWith(
            rangeBlock("PlatenInputCaps", 150, 600, 150, 150, 600, 150),
            rangeBlock("AdfSimplexInputCaps", 300, 600, 300, 300, 600, 300)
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
        val caps = capsWith(
            """
            <scan:SupportedResolutions>
              <scan:ResolutionRange>
                <scan:XResolutionRange><scan:Min>150</scan:Min><scan:Max>600</scan:Max><scan:Step>150</scan:Step></scan:XResolutionRange>
                <scan:YResolutionRange><scan:Min>150</scan:Min><scan:Max>600</scan:Max><scan:Step>150</scan:Step></scan:YResolutionRange>
              </scan:ResolutionRange>
            </scan:SupportedResolutions>
            """.trimIndent()
        )
        assertEquals("150-600-150", caps.resolutionsFor(true).range)
        assertEquals("150-600-150", caps.resolutionsFor(false).range)
    }

    @Test
    fun `a scanner that publishes no resolution at all keeps the common values`() {
        // No range and no list is "nothing published", which must NOT become a refusal.
        val caps = capsWith("<scan:PlatenInputCaps><scan:MaxWidth>2480</scan:MaxWidth></scan:PlatenInputCaps>")
        assertTrue(caps.resolutionsFor(false).isEmpty)
        val plan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 300), caps)
        assertEquals(300, (plan as ScanBounds.Plan.Approved).dpi)
    }
}
