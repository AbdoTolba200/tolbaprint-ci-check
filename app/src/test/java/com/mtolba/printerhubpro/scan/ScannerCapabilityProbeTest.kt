package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannerCapabilityProbeTest {
    @Test
    fun `eSCL capabilities are parsed into truthful scanner features`() {
        val result = ScannerCapabilityProbe.parse(
            """
            <ScannerCapabilities><Platen><Flatbed>true</Flatbed></Platen>
              <Adf><AdfSimplex>true</AdfSimplex><AdfDuplex>true</AdfDuplex></Adf>
              <ColorModes><Color/><Grayscale/></ColorModes>
              <SupportedResolutions><DiscreteResolution><XResolution>300</XResolution></DiscreteResolution></SupportedResolutions>
              <InputSource> A4 Letter </InputSource>
            </ScannerCapabilities>
            """.trimIndent(),
            "http://192.168.1.10/eSCL/ScannerCapabilities"
        )
        assertTrue(result.available)
        assertEquals("eSCL/AirScan", result.protocol)
        assertTrue(result.flatbed)
        assertTrue(result.adf)
        assertTrue(result.duplex)
        assertTrue(result.resolutionsDpi.contains(300))
        assertTrue(result.colorModes.contains("Color"))
        assertTrue(result.pageSizes.contains("A4"))
    }

    @Test
    fun `empty response is unavailable rather than a scanner claim`() {
        val result = ScannerCapabilityProbe.parse("", "")
        assertFalse(result.available)
        assertEquals("EMPTY_RESPONSE", result.reason)
    }
}
