package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.85: a reason leaves the validator as a key plus the values its sentence needs, never as a
 * sentence. The app speaks Arabic and English, so a sentence written in the validator could only
 * ever speak one of them; the interface words the key.
 *
 * The refusal keys carry no prefix saying which path caught the value, because the same rule is
 * checked here and in PrintSettingsValidation and the interface must have one name for it.
 *
 * These fail if a prose sentence comes back into either payload, or if the value a refusal is
 * about stops travelling with it.
 */
class Row50_85ReasonsAreKeysTest {

    private fun containsArabic(text: String): Boolean = text.any { it in '\u0600'..'\u06FF' }

    private fun assertKey(value: String) {
        assertTrue("not a reason key: $value", Regex("[A-Z0-9_]+").matches(value))
        assertFalse("a sentence reached the payload: $value", containsArabic(value))
    }

    /**
     * A parameter name is an identifier the screen's table knows - lowerCamelCase like `max` or
     * `pagesPerSheet` - not a key. The key grammar (uppercase, underscores) governs the reason and the
     * values, not the names beside them.
     */
    private fun assertParamName(name: String) {
        assertTrue("not a parameter name: $name", Regex("[a-z][A-Za-z0-9]*").matches(name))
        assertFalse("a sentence reached the payload: $name", containsArabic(name))
    }

    @Test
    fun `an adjusted preset reports keys and the values the adjustment already carries`() {
        val validation = PresetValidator.validate(
            protocol = "IPP",
            paperSource = "TRAY1",
            paperSize = "A4",
            quality = "NORMAL",
            colorMode = "COLOR",
            duplexMode = "DUPLEX_LONG",
            margins = "",
            supportedPaperSources = "auto",
            supportedPaperSizes = "iso_a5_148x210mm",
            supportedColorModes = "monochrome",
            supportedDuplexModes = "one-sided"
        )

        assertEquals(PresetValidationResult.ADJUSTED, validation.result)
        assertTrue(validation.reasons.isNotEmpty())
        validation.reasons.forEach(::assertKey)
        validation.adjustments.forEach { assertKey(it.reason) }
        val paperSize = validation.adjustments.first { it.field == "paperSize" }
        assertEquals("PRESET_ADJUSTED_PAPER_SIZE", paperSize.reason)
        assertEquals("the values its sentence needs stay on the adjustment", "A4", paperSize.from)
        assertEquals("UNKNOWN", paperSize.to)
    }

    @Test
    fun `an invalid preset reports the missing-field key`() {
        val validation = PresetValidator.validate(
            protocol = "IPP",
            paperSource = "",
            paperSize = "A4",
            quality = "NORMAL",
            colorMode = "COLOR",
            duplexMode = "SIMPLEX",
            margins = "",
            supportedPaperSources = "auto",
            supportedPaperSizes = "A4",
            supportedColorModes = "color",
            supportedDuplexModes = "one-sided"
        )

        assertEquals(PresetValidationResult.INVALID, validation.result)
        assertEquals(listOf("PRESET_MISSING_PAPER_SOURCE"), validation.reasons)
    }

    @Test
    fun `a refused job reports a key and the limit it names`() {
        val limits = JobSettingLimits(
            copiesMin = null,
            copiesMax = 5,
            pagesPerSheetSupported = null,
            collationSupported = null
        )
        val violations = JobSettingsValidator.validate(
            JobSettingsRequest(copies = 500, pagesPerSheet = 1, collate = false),
            limits
        )

        assertTrue(violations.isNotEmpty())
        violations.forEach { assertKey(it.reason) }
        val copies = violations.first { it.field == "copies" }
        assertEquals("COPIES_ABOVE_MAX", copies.reason)
        assertEquals("5", copies.params["max"])
    }

    @Test
    fun `every refusal in a multi-violation job is a key, and the values stay machine values`() {
        val limits = JobSettingLimits(1, 5, listOf(1, 2), false)
        val violations = JobSettingsValidator.validate(JobSettingsRequest(9, 4, true), limits)

        assertEquals(listOf("copies", "pagesPerSheet"), violations.map { it.field })
        violations.forEach { violation ->
            assertKey(violation.reason)
            violation.params.forEach { (name, value) ->
                assertParamName(name)
                assertFalse("a sentence reached the payload: $value", containsArabic(value))
            }
        }
        assertEquals("5", violations[0].params["max"])
        assertEquals("4", violations[1].params["pagesPerSheet"])
    }

    @Test
    fun `no refusal key says which path caught the value`() {
        val limits = JobSettingLimits(1, 5, listOf(1, 2), true)
        val violations = JobSettingsValidator.validate(
            JobSettingsRequest(copies = 9, pagesPerSheet = 4, collate = true),
            limits
        )
        violations.forEach { violation ->
            assertFalse(
                "the same rule must have one name on both paths: ${violation.reason}",
                violation.reason.startsWith("JOB_")
            )
        }
    }
}
