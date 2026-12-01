package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannerRangeTest {

    private fun capsFor(xml: String) = ScannerCapabilityProbe.parse(xml, "http://10.0.0.9:80/eSCL/ScannerCapabilities")

    @Test
    fun `a published range is rendered min-max-step`() {
        val caps = capsFor(
            """
            <scan:ScannerCapabilities>
              <scan:SupportedResolutions><scan:ResolutionRange>
                <scan:XResolutionRange><scan:Min>150</scan:Min><scan:Max>600</scan:Max><scan:Normal>300</scan:Normal><scan:Step>150</scan:Step></scan:XResolutionRange>
                <scan:YResolutionRange><scan:Min>150</scan:Min><scan:Max>600</scan:Max><scan:Normal>300</scan:Normal><scan:Step>150</scan:Step></scan:YResolutionRange>
              </scan:ResolutionRange></scan:SupportedResolutions>
            </scan:ScannerCapabilities>
            """.trimIndent()
        )
        assertEquals("150-600-150", caps.resolutionRange)
    }

    @Test
    fun `x and y are intersected`() {
        val caps = capsFor(
            """
            <scan:ScannerCapabilities>
              <scan:ResolutionRange>
                <scan:XResolutionRange><scan:Min>75</scan:Min><scan:Max>600</scan:Max><scan:Step>1</scan:Step></scan:XResolutionRange>
                <scan:YResolutionRange><scan:Min>150</scan:Min><scan:Max>300</scan:Max><scan:Step>1</scan:Step></scan:YResolutionRange>
              </scan:ResolutionRange>
            </scan:ScannerCapabilities>
            """.trimIndent()
        )
        assertEquals("150-300", caps.resolutionRange)
    }

    @Test
    fun `a list-only scanner has no range`() {
        val caps = capsFor(
            """
            <scan:ScannerCapabilities><scan:SupportedResolutions><scan:DiscreteResolutions>
              <scan:DiscreteResolution><scan:XResolution>300</scan:XResolution><scan:YResolution>300</scan:YResolution></scan:DiscreteResolution>
            </scan:DiscreteResolutions></scan:SupportedResolutions></scan:ScannerCapabilities>
            """.trimIndent()
        )
        assertEquals("", caps.resolutionRange)
        assertEquals(listOf(300), caps.resolutionsDpi)
    }

    @Test
    fun `the planned dpi respects the published step`() {
        val caps = capsFor(
            """
            <scan:ScannerCapabilities>
              <scan:ResolutionRange>
                <scan:XResolutionRange><scan:Min>150</scan:Min><scan:Max>600</scan:Max><scan:Step>150</scan:Step></scan:XResolutionRange>
              </scan:ResolutionRange>
            </scan:ScannerCapabilities>
            """.trimIndent()
        )
        val plan = EslScanPlan.plannedScan(EslScanPlan.Request(resolutionDpi = 500), caps)
        assertTrue(plan is ScanBounds.Plan.Approved)
        val approved = plan as ScanBounds.Plan.Approved
        assertEquals(450, approved.dpi)
        assertEquals(500, approved.adjustedFrom)
    }
}
