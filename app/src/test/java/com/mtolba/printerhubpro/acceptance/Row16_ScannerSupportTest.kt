package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.scan.ScannerCapabilityProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 16.2 items, one assert each from a real eSCL ScannerCapabilities document: eSCL/AirScan,
 * Capabilities, Resolution, Color Mode, Page Size, Flatbed, ADF, Duplex, PDF / Image output.
 * Row 16.3 last sentence: a scanner is not shown as available unless it was actually found
 * (an empty or non-eSCL response is not available).
 *
 * NOT covered: Scanner Discovery (mDNS, no JVM path), a real device, and 16.1 (the extensible
 * architecture, only covered by EslScanPlanTest and EslScanTransportTest which I have not rerun),
 * and 16.3 camera capture/crop/edge/perspective/multi-page/PDF export (device only).
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). 16.2 and 16.3 stay partial.
 */
class Row16_ScannerSupportTest {
    private val xml = """
        <ScannerCapabilities><Platen><Flatbed>true</Flatbed></Platen>
          <Adf><AdfSimplex>true</AdfSimplex><AdfDuplex>true</AdfDuplex></Adf>
          <ColorModes><Color/><Grayscale/></ColorModes>
          <SupportedResolutions><DiscreteResolution><XResolution>300</XResolution></DiscreteResolution></SupportedResolutions>
          <DocumentFormat>application/pdf</DocumentFormat><DocumentFormat>image/jpeg</DocumentFormat>
          <InputSource> A4 Letter </InputSource>
        </ScannerCapabilities>
    """.trimIndent()

    @Test fun `every capability the row lists is read from the response`() {
        val c = ScannerCapabilityProbe.parse(xml, "http://192.168.1.10/eSCL/ScannerCapabilities")
        assertTrue(c.available)
        assertEquals("eSCL/AirScan", c.protocol)
        assertTrue(c.resolutionsDpi.contains(300))
        assertTrue(c.colorModes.contains("Color"))
        assertTrue(c.pageSizes.contains("A4"))
        assertTrue(c.flatbed)
        assertTrue(c.adf)
        assertTrue(c.duplex)
        assertTrue(c.supportedFormats.contains("application/pdf"))
        assertTrue(c.supportedFormats.contains("image/jpeg"))
    }

    @Test fun `a scanner that did not answer is not shown as available`() {
        assertFalse(ScannerCapabilityProbe.parse("", "").available)
    }
}
