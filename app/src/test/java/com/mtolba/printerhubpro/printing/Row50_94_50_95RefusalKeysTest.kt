package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.94 and 50.95: every refusal this app makes about print settings leaves as a key plus the values
 * its sentence needs, never as a sentence. The app speaks Arabic and English, so the wording belongs to
 * the screen; the screen receives the key at print_setup_screen.dart, which joins the reasons it is
 * given.
 *
 * These fail if a prose sentence comes back into the payload, or if the value a refusal is about stops
 * travelling with it.
 *
 * The count, recorded here because two numbers are on the record for this row. At f5218e8
 * PrintSettingsValidation.kt is 324 lines with 31 lines carrying an Arabic character and 31 Arabic
 * double-quoted literals, 30 of them unique: the page-range "not a number" sentence appears twice, once
 * for the start of a range and once for its end. The count of 23 in circulation is the same measurement
 * taken after the page-range block had already been keyed, so it counts the file minus those eight
 * sentences and undercounts the row. The row is 31, and all 31 are keys now.
 */
class Row50_94_50_95RefusalKeysTest {

    private fun containsArabic(text: String): Boolean = text.any { it in '\u0600'..'\u06FF' }

    private fun assertKey(value: String) {
        assertTrue("not a key: $value", Regex("[A-Z0-9_]+").matches(value))
        assertFalse("a sentence reached the payload: $value", containsArabic(value))
    }

    private fun assertAllKeys(violations: List<PrintSettingViolation>) {
        assertTrue(violations.isNotEmpty())
        violations.forEach { violation ->
            assertKey(violation.reason)
            violation.params.forEach { (name, value) ->
                assertParamName(name)
                assertFalse("a sentence reached the payload: $value", containsArabic(value))
            }
        }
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
    fun `every refusal the app makes on its own is a key`() {
        val violations = PrintSettingsValidator.validate(
            PrintSettingsRequest(
                copies = 0,
                pageRange = "3-1",
                orientation = "SIDEWAYS",
                colorMode = "SEPIA",
                duplex = "SOMETIMES",
                duplexEdge = "TOP",
                resolution = "600dpi",
                scaling = "custom:80",
                marginMm = 60.0,
                pagesPerSheet = 3
            ),
            PrintSettingsSupport()
        )

        assertAllKeys(violations)
        assertTrue(violations.size >= 8)
        assertEquals("COPIES_AT_LEAST_ONE", violations.single { it.field == "copies" }.reason)
        assertEquals("PAGE_RANGE_ENDS_BEFORE_START", violations.single { it.field == "pageRange" }.reason)
        assertEquals("ORIENTATION_UNKNOWN", violations.single { it.field == "orientation" }.reason)
        assertEquals("COLOR_MODE_UNKNOWN", violations.single { it.field == "colorMode" }.reason)
        assertEquals("DUPLEX_UNKNOWN", violations.single { it.field == "duplex" }.reason)
        assertEquals("DUPLEX_EDGE_UNKNOWN", violations.single { it.field == "duplexEdge" }.reason)
        assertEquals("RESOLUTION_MALFORMED", violations.single { it.field == "resolution" }.reason)
        assertEquals("PAGES_PER_SHEET_UNSUPPORTED", violations.single { it.field == "pagesPerSheet" }.reason)
    }

    @Test
    fun `the values a refusal is about travel with it`() {
        val violations = PrintSettingsValidator.validate(
            PrintSettingsRequest(scaling = "custom:80", marginMm = 60.0, pageRange = "9-11"),
            PrintSettingsSupport(pageCount = 10)
        )

        val scaling = violations.single { it.field == "scaling" }
        assertEquals("CUSTOM_SCALE_PERCENT_REFUSED", scaling.reason)
        assertEquals("80", scaling.params["percent"])

        val margins = violations.single { it.field == "margins" }
        assertEquals("MARGIN_OUT_OF_RANGE", margins.reason)
        assertEquals("60.0", margins.params["marginMm"])
        assertEquals("50.0", margins.params["maxMarginMm"])

        val range = violations.single { it.field == "pageRange" }
        assertEquals("PAGE_RANGE_BEYOND_DOCUMENT", range.reason)
        assertEquals("10", range.params["pageCount"])
        assertEquals("11", range.params["page"])
    }

    @Test
    fun `an edge with duplex off is its own key`() {
        val violation = PrintSettingsValidator.validate(
            PrintSettingsRequest(duplex = "one-sided", duplexEdge = "long-edge"),
            PrintSettingsSupport()
        ).single { it.field == "duplexEdge" }

        assertEquals("DUPLEX_EDGE_WITHOUT_DUPLEX", violation.reason)
        assertTrue(violation.params.isEmpty())
    }

    @Test
    fun `a printer that reported a limit is named in the key's values`() {
        val violations = PrintSettingsValidator.validate(
            PrintSettingsRequest(copies = 9, paperSize = "A5", inputTray = "TRAY9"),
            PrintSettingsSupport(
                copiesMin = 1,
                copiesMax = 5,
                paperSizes = setOf("iso_a4_210x297mm"),
                inputTrays = setOf("TRAY1")
            )
        )

        assertAllKeys(violations)
        assertEquals("COPIES_ABOVE_MAX", violations.single { it.field == "copies" }.reason)
        assertEquals("5", violations.single { it.field == "copies" }.params["max"])
        assertEquals("PAPER_SIZE_UNSUPPORTED", violations.single { it.field == "paperSize" }.reason)
        assertEquals("A5", violations.single { it.field == "paperSize" }.params["paperSize"])
        assertEquals("PAPER_SOURCE_UNSUPPORTED", violations.single { it.field == "inputTray" }.reason)
        assertEquals("TRAY9", violations.single { it.field == "inputTray" }.params["paperSource"])
    }

    @Test
    fun `a missing custom preset is a key, not a sentence`() {
        val application = NamedPresets.apply(NamedPresetKind.CUSTOM, PrintSettingsSupport(), custom = null)

        val violation = application.violations.single()
        assertEquals("preset", violation.field)
        assertEquals("PRESET_NOT_SAVED", violation.reason)
        assertKey(violation.reason)
    }
}
