package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 7.3: each of the settings that can be refused is validated before a job is sent. One setting at
 * a time is set to a value the printer lacks or that is malformed, and exactly that field is refused.
 *
 * Collation is not among them any more, and that is a decision rather than a gap: the payload carries a
 * collation setting and an IPP job sends multiple-document-handling, but a printer that did not report
 * the collated keyword still prints - three uncollated copies are worth more than a job that never runs -
 * so the fact is carried and the setup screen says so. A setting that can never refuse does not belong in
 * a list of settings that refuse.
 */
class Row7_3EveryRefusableSettingTest {

    private val support = PrintSettingsSupport(
        paperSizes = setOf("A4"), colorModes = setOf("MONOCHROME"), duplexModes = setOf("NONE"),
        qualities = setOf("Normal"), resolutions = setOf("600x600"), mediaTypes = setOf("Plain"),
        inputTrays = setOf("Tray 1"), outputBins = setOf("Top"), finishing = setOf("None"),
        scalingModes = setOf("fit"), copiesMin = 1, copiesMax = 10, pagesPerSheet = setOf(1, 2),
        collationSupported = false, borderlessSupported = false, pageCount = 5
    )

    private fun refused(request: PrintSettingsRequest) =
        PrintSettingsValidator.validate(request, support).map { it.field }

    @Test
    fun eachSettingIsRefusedOnItsOwn() {
        val cases = listOf(
            "copies" to PrintSettingsRequest(copies = 11),
            "pageRange" to PrintSettingsRequest(pageRange = "1-9"),
            "paperSize" to PrintSettingsRequest(paperSize = "A3"),
            "orientation" to PrintSettingsRequest(orientation = "UPSIDE_DOWN"),
            "colorMode" to PrintSettingsRequest(colorMode = "COLOR"),
            "duplex" to PrintSettingsRequest(duplex = "LONG_EDGE"),
            "duplexEdge" to PrintSettingsRequest(duplex = "NONE", duplexEdge = "LONG_EDGE"),
            "quality" to PrintSettingsRequest(quality = "High"),
            "resolution" to PrintSettingsRequest(resolution = "1200x1200"),
            "mediaType" to PrintSettingsRequest(mediaType = "Photo"),
            "inputTray" to PrintSettingsRequest(inputTray = "Tray 9"),
            "outputBin" to PrintSettingsRequest(outputBin = "Rear"),
            "scaling" to PrintSettingsRequest(scaling = "fill"),
            "margins" to PrintSettingsRequest(marginMm = 80.0),
            "pagesPerSheet" to PrintSettingsRequest(pagesPerSheet = 4),
            "borderless" to PrintSettingsRequest(borderless = true),
            "finishing" to PrintSettingsRequest(finishing = "Staple")
        )
        assertEquals(17, cases.size)
        for ((field, request) in cases) {
            assertEquals(field, listOf(field), refused(request))
        }
    }

    @Test
    fun aJobInsideEverythingThePrinterReportedPasses() {
        val ok = PrintSettingsRequest(
            copies = 2, pageRange = "1-3,5", paperSize = "A4", colorMode = "MONOCHROME", duplex = "NONE",
            quality = "Normal", resolution = "600x600", mediaType = "Plain", inputTray = "Tray 1",
            outputBin = "Top", scaling = "fit", marginMm = 5.0, pagesPerSheet = 2, finishing = "None"
        )
        assertTrue(refused(ok).isEmpty())
    }

    @Test
    fun theSetThePrinterSaidNothingAboutRefusesNothing() {
        val empty = PrintSettingsSupport()
        val wild = PrintSettingsRequest(paperSize = "A3", quality = "High", mediaType = "Photo", inputTray = "X", outputBin = "Y", finishing = "Staple")
        assertTrue(PrintSettingsValidator.validate(wild, empty).isEmpty())
    }
}
