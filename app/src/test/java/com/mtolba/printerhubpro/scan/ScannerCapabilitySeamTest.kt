package com.mtolba.printerhubpro.scan

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 16/51: the seam the port crosses. The parse is in Rust and the plan is in Kotlin, and the two meet
 * at one JSON object. Nothing else in the suite crosses that line: the Rust tests prove the parse, the
 * literal-built tests prove the plan, and only this test proves the two agree about what a field is
 * called.
 *
 * The JSON below was captured from the engine, not written by hand: it is the output of
 * `serde_json::to_string` for the capability answer the Rust test `a_real_capability_answer_fills_the
 * _fields_it_names` parses. A key renamed on the engine side arrives here as the field's default, and
 * an empty capability reads exactly like a device that said nothing - which is why this assertion is
 * the one that matters.
 *
 * Robolectric, because org.json on the unit-test classpath is a stub that returns defaults
 * (`returnDefaultValues = true`), and a stub would make this test pass no matter what the keys are.
 */
@RunWith(RobolectricTestRunner::class)
class ScannerCapabilitySeamTest {

    private val engineJson = """
        {"available":true,"protocol":"eSCL/AirScan","sourceUrl":"http://10.0.0.5:80/eSCL/ScannerCapabilities","resolutionsDpi":[300,600],"colorModes":["Grayscale","Color","RGB","Gray"],"pageSizes":[],"flatbed":false,"adf":true,"duplex":true,"reason":"ScannerCapabilities response received","colorModeTokens":["RGB24","Grayscale8"],"supportedFormats":["image/jpeg","application/pdf"],"platenMaxWidth":2550,"platenMaxHeight":3508,"adfMaxWidth":2550,"adfMaxHeight":4200,"adfDuplexer":true,"feederCapacity":50,"resolutionRange":"","platenResolutions":{"dpi":[300,600],"range":""},"adfResolutions":{"dpi":[],"range":""},"adfDuplexResolutions":{"dpi":[],"range":""}}
    """.trimIndent()

    @Test
    fun `the engine's capability json becomes the kotlin value the plan reads`() {
        val caps = ScannerCapabilityProbe.capabilitiesFromJson(JSONObject(engineJson))
        assertTrue(caps.available)
        assertEquals("eSCL/AirScan", caps.protocol)
        assertEquals("http://10.0.0.5:80/eSCL/ScannerCapabilities", caps.sourceUrl)
        assertEquals(listOf(300, 600), caps.resolutionsDpi)
        assertTrue(caps.colorModes.contains("Color"))
        assertTrue(caps.adf && caps.duplex && caps.adfDuplexer)
        assertFalse(caps.flatbed)
        assertEquals(2550, caps.platenMaxWidth)
        assertEquals(3508, caps.platenMaxHeight)
        assertEquals(4200, caps.adfMaxHeight)
        assertEquals(50, caps.feederCapacity)
        assertEquals(listOf("image/jpeg", "application/pdf"), caps.supportedFormats)
        assertEquals(listOf("RGB24", "Grayscale8"), caps.colorModeTokens)
        assertEquals(listOf(300, 600), caps.platenResolutions.dpi)
        assertEquals("", caps.platenResolutions.range)
        assertTrue(caps.adfResolutions.isEmpty)
    }

    @Test
    fun `a capability the engine refused arrives as no capability rather than as a default one`() {
        val refused = """{"available":false,"protocol":"","sourceUrl":"","resolutionsDpi":[],"colorModes":[],"pageSizes":[],"flatbed":false,"adf":false,"duplex":false,"reason":"EMPTY_RESPONSE","colorModeTokens":[],"supportedFormats":[],"platenMaxWidth":0,"platenMaxHeight":0,"adfMaxWidth":0,"adfMaxHeight":0,"adfDuplexer":false,"feederCapacity":0,"resolutionRange":"","platenResolutions":{"dpi":[],"range":""},"adfResolutions":{"dpi":[],"range":""},"adfDuplexResolutions":{"dpi":[],"range":""}}"""
        val caps = ScannerCapabilityProbe.capabilitiesFromJson(JSONObject(refused))
        assertFalse(caps.available)
        assertEquals("EMPTY_RESPONSE", caps.reason)
        assertTrue(caps.resolutionsFor(false).isEmpty)
        assertTrue(caps.resolutionsFor(true).isEmpty)
    }
}
