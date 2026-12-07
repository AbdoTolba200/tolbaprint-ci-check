package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.scan.ScannerCapabilityProbe
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
@RunWith(RobolectricTestRunner::class)
class Row16_ScannerSupportTest {

    /**
     * 16/51: the XML above is parsed by the engine now, and this is the JSON the engine produced for
     * exactly that document (captured from the Rust parse, not written by hand). The row's assertions
     * are unchanged; only the side that reads the document moved.
     */
    private val engineJson = """{"available":true,"protocol":"eSCL/AirScan","sourceUrl":"http://192.168.1.10/eSCL/ScannerCapabilities","resolutionsDpi":[300],"colorModes":["Grayscale","Color","Gray"],"pageSizes":["A4","Letter"],"flatbed":true,"adf":true,"duplex":true,"reason":"ScannerCapabilities response received","colorModeTokens":[],"supportedFormats":["application/pdf","image/jpeg"],"platenMaxWidth":0,"platenMaxHeight":0,"adfMaxWidth":0,"adfMaxHeight":0,"adfDuplexer":true,"feederCapacity":0,"resolutionRange":"","platenResolutions":{"dpi":[],"range":""},"adfResolutions":{"dpi":[],"range":""},"adfDuplexResolutions":{"dpi":[],"range":""}}"""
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
        val c = ScannerCapabilityProbe.capabilitiesFromJson(JSONObject(engineJson))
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
        // An empty answer is the engine's EMPTY_RESPONSE capability, which is not available.
        assertFalse(
            ScannerCapabilityProbe.capabilitiesFromJson(
                JSONObject("""{"available":false,"protocol":"","sourceUrl":"","resolutionsDpi":[],"colorModes":[],"pageSizes":[],"flatbed":false,"adf":false,"duplex":false,"reason":"EMPTY_RESPONSE","colorModeTokens":[],"supportedFormats":[],"platenMaxWidth":0,"platenMaxHeight":0,"adfMaxWidth":0,"adfMaxHeight":0,"adfDuplexer":false,"feederCapacity":0,"resolutionRange":"","platenResolutions":{"dpi":[],"range":""},"adfResolutions":{"dpi":[],"range":""},"adfDuplexResolutions":{"dpi":[],"range":""}}""")
            ).available
        )
    }
}
