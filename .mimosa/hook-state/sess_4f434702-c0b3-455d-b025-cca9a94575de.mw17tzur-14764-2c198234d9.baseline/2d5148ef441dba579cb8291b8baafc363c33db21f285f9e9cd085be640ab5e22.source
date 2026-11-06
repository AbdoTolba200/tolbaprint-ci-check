package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the pure capability-confidence layer (spec §6).
 *
 * The rules under test are the documented derivation rules in
 * [CapabilityConfidence]: confidence is derived from stored evidence
 * (capabilityTruth + lastCapabilitiesSync + comma strings), never invented.
 */
class CapabilityConfidenceTest {

    private val now = 1_700_000_000_000L

    private fun inputs(
        truth: String = CapabilityAvailability.AVAILABLE.name,
        sync: Long = 0L,
        paperSources: String = "",
        paperSizes: String = "",
        qualities: String = "",
        colorModes: String = "",
        duplexModes: String = "",
        resolutions: String = "",
        mediaTypes: String = ""
    ) = CapabilityInputs(
        capabilityTruth = truth,
        lastCapabilitiesSync = sync,
        supportedPaperSources = paperSources,
        supportedPaperSizes = paperSizes,
        supportedQualities = qualities,
        supportedColorModes = colorModes,
        supportedDuplexModes = duplexModes,
        supportedResolutions = resolutions,
        supportedMediaTypes = mediaTypes
    )

    private fun byKey(attributes: List<CapabilityAttribute>, key: String) =
        attributes.first { it.key == key }

    // ---- R1: blank stored value -> honest UNKNOWN, never a claim ----

    @Test
    fun `blank values produce unknown state with inferred confidence`() {
        val attributes = CapabilityConfidence.buildAttributes(inputs())
        assertEquals(7, attributes.size)
        attributes.forEach { attribute ->
            assertEquals(AttributeState.UNKNOWN, attribute.state)
            assertEquals(AttributeConfidence.INFERRED, attribute.confidence)
            assertEquals("", attribute.value)
        }
    }

    @Test
    fun `never synced snapshot is sourced as saved`() {
        val attributes = CapabilityConfidence.buildAttributes(inputs())
        attributes.forEach { attribute ->
            assertEquals(CapabilityConfidence.SOURCE_SAVED, attribute.source)
            assertEquals(0L, attribute.lastVerifiedAt)
        }
    }

    // ---- R2: values + AVAILABLE -> SUPPORTED + CONFIRMED ----

    @Test
    fun `available truth with values yields supported confirmed`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(paperSizes = "A4,LETTER", colorModes = "MONO")
        )
        val sizes = byKey(attributes, "supportedPaperSizes")
        assertEquals(AttributeState.SUPPORTED, sizes.state)
        assertEquals(AttributeConfidence.CONFIRMED, sizes.confidence)
        assertEquals("A4,LETTER", sizes.value)
        val colors = byKey(attributes, "supportedColorModes")
        assertEquals(AttributeConfidence.CONFIRMED, colors.confidence)
        assertEquals("MONO", colors.value)
    }

    @Test
    fun `synced snapshot is sourced as live query with verified timestamp`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(sync = now, paperSizes = "A4")
        )
        val sizes = byKey(attributes, "supportedPaperSizes")
        assertEquals(CapabilityConfidence.SOURCE_LIVE_QUERY, sizes.source)
        assertEquals(now, sizes.lastVerifiedAt)
    }

    // ---- R3: values + LIMITED -> SUPPORTED + REPORTED ----

    @Test
    fun `limited truth downgrades confidence to reported`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(truth = CapabilityAvailability.LIMITED.name, paperSizes = "A4")
        )
        val sizes = byKey(attributes, "supportedPaperSizes")
        assertEquals(AttributeState.SUPPORTED, sizes.state)
        assertEquals(AttributeConfidence.REPORTED, sizes.confidence)
    }

    // ---- R4: values + UNKNOWN/NOT_REPORTED truth -> SUPPORTED + INFERRED ----

    @Test
    fun `unknown truth with stored values stays inferred`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(truth = CapabilityAvailability.UNKNOWN.name, paperSizes = "A4")
        )
        val sizes = byKey(attributes, "supportedPaperSizes")
        assertEquals(AttributeState.SUPPORTED, sizes.state)
        assertEquals(AttributeConfidence.INFERRED, sizes.confidence)
    }

    @Test
    fun `not reported truth with stored values stays inferred`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(truth = CapabilityAvailability.NOT_REPORTED.name, paperSources = "TRAY1")
        )
        val sources = byKey(attributes, "supportedPaperSources")
        assertEquals(AttributeState.SUPPORTED, sources.state)
        assertEquals(AttributeConfidence.INFERRED, sources.confidence)
    }

    // ---- R5: UNSUPPORTED truth ----

    @Test
    fun `unsupported truth with blank value is reported unsupported`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(truth = CapabilityAvailability.UNSUPPORTED.name)
        )
        attributes.forEach { attribute ->
            assertEquals(AttributeState.UNSUPPORTED, attribute.state)
            assertEquals(AttributeConfidence.REPORTED, attribute.confidence)
        }
    }

    @Test
    fun `concrete values win over unsupported truth flag`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(truth = CapabilityAvailability.UNSUPPORTED.name, paperSizes = "A4")
        )
        val sizes = byKey(attributes, "supportedPaperSizes")
        assertEquals(AttributeState.SUPPORTED, sizes.state)
        assertEquals(AttributeConfidence.INFERRED, sizes.confidence)
        assertEquals("A4", sizes.value)
    }

    // ---- summary ----

    @Test
    fun `summary counts confirmed reported and unknown buckets`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(
                sync = now,
                paperSizes = "A4",
                colorModes = "MONO",
                duplexModes = "SIMPLEX"
            )
        )
        // 3 CONFIRMED + 0 REPORTED + 4 INFERRED (blank strings).
        assertEquals("3 خاصية مؤكدة، 0 مبلَّغة، 4 غير معروفة", CapabilityConfidence.confidenceSummary(attributes))
    }

    @Test
    fun `summary reports limited truth as reported bucket`() {
        val attributes = CapabilityConfidence.buildAttributes(
            inputs(truth = CapabilityAvailability.LIMITED.name, paperSizes = "A4")
        )
        assertEquals("0 خاصية مؤكدة، 1 مبلَّغة، 6 غير معروفة", CapabilityConfidence.confidenceSummary(attributes))
    }

    // ---- attribute identity ----

    @Test
    fun `all seven attribute keys and arabic labels are present`() {
        val attributes = CapabilityConfidence.buildAttributes(inputs(paperSizes = "A4"))
        val keys = attributes.map { it.key }
        assertEquals(
            listOf(
                "supportedPaperSources",
                "supportedPaperSizes",
                "supportedQualities",
                "supportedColorModes",
                "supportedDuplexModes",
                "supportedResolutions",
                "supportedMediaTypes"
            ),
            keys
        )
        assertTrue(attributes.all { it.label.isNotBlank() })
        assertEquals("أحجام الورق", byKey(attributes, "supportedPaperSizes").label)
    }

    // ---- PrinterDevice adapter ----

    @Test
    fun `capability inputs adapter mirrors printer fields`() {
        val printer = PrinterDevice(
            name = "Office Laser",
            ip = "192.168.1.50",
            capabilityTruth = CapabilityAvailability.AVAILABLE.name,
            lastCapabilitiesSync = now,
            supportedPaperSizes = "A4",
            supportedDuplexModes = "SIMPLEX"
        )
        val inputs = CapabilityInputs.from(printer)
        assertEquals(CapabilityAvailability.AVAILABLE.name, inputs.capabilityTruth)
        assertEquals(now, inputs.lastCapabilitiesSync)
        assertEquals("A4", inputs.supportedPaperSizes)
        assertEquals("SIMPLEX", inputs.supportedDuplexModes)

        val attributes = CapabilityConfidence.buildAttributes(CapabilityConfidence.capabilityInputs(printer))
        assertEquals(AttributeConfidence.CONFIRMED, byKey(attributes, "supportedPaperSizes").confidence)
        assertEquals(AttributeState.UNKNOWN, byKey(attributes, "supportedQualities").state)
    }
}
