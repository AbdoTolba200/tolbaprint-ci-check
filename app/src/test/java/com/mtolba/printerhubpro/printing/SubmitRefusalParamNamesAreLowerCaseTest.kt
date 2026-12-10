package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The param names the refusal vocabulary documents and the ones it writes are the same names, and every one of
 * them starts lowercase. The screen-side table keys them lowercase; a name with a capital first letter matches
 * nothing there, so the value drops out and the sentence reads short - true, but without the number.
 *
 * Two assertions, because they fail for different mistakes: the first catches a new name added in the wrong
 * case, the second catches a name changed in params() and not in the table (or the reverse), which is the
 * drift that produced the mismatch in the first place.
 */
class SubmitRefusalParamNamesAreLowerCaseTest {

    private val settings = PrintSettings(
        printerName = "P",
        trayName = "Tray 9",
        mediaSize = "A4",
        mediaType = "عادي",
        colour = PrintColour.COLOUR,
        quality = PrintQuality.NORMAL,
        duplex = true,
        finishing = "staple",
        copies = 5
    )

    private val caps = PrinterCaps(
        mediaSizes = listOf("A5", "Letter"),
        colour = false,
        duplex = false,
        finishings = emptySet(),
        trays = listOf("Tray 1", "Tray 2"),
        maxCopies = 2
    )

    private val facts = DocumentFacts(totalPages = 3, pageSizes = listOf("A5"), colourPages = 2)

    @Test
    fun `every documented param name starts lowercase`() {
        SubmitRefusalVocabulary.PARAMS.forEach { (code, names) ->
            names.forEach { name ->
                assertTrue(
                    "$code documents a param name the screen-side table cannot match: $name",
                    name.isNotEmpty() && name.first().isLowerCase()
                )
            }
        }
    }

    @Test
    fun `the names params writes are exactly the names the table documents`() {
        val findings = PrintCompatibility.check(settings, caps, facts)
        val params = SubmitRefusalVocabulary.params(findings, settings, caps, facts)
        val codes = SubmitRefusalVocabulary.codesIn(params)

        listOf("MEDIA_SIZE_UNSUPPORTED", "TRAY_UNKNOWN", "COPIES_ABOVE_LIMIT").forEach { code ->
            val index = codes.indexOf(code)
            assertTrue("fixture: $code must be produced or this proves nothing", index >= 0)
            assertEquals(
                "the values $code carries are not the ones its entry documents",
                SubmitRefusalVocabulary.PARAMS.getValue(code).toSet(),
                SubmitRefusalVocabulary.valuesIn(params, index).keys
            )
        }
    }
}
