package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §7.3: a setting is refused, never adjusted, and a printer that reported nothing refuses
 * nothing.
 */
class PrintSettingsValidatorTest {

    private val reported = PrintSettingsSupport(
        paperSizes = setOf("A4", "Letter"),
        colorModes = setOf("Color", "Monochrome"),
        duplexModes = setOf("none", "long-edge"),
        qualities = setOf("Draft", "Normal", "High"),
        resolutions = setOf("600x600", "1200x1200"),
        mediaTypes = setOf("Plain", "Photo"),
        inputTrays = setOf("Tray 1", "Manual Feed"),
        outputBins = setOf("Output"),
        finishing = setOf("Staple"),
        scalingModes = setOf("auto", "fit", "fill", "none"),
        copiesMin = 1,
        copiesMax = 99,
        pagesPerSheet = setOf(1, 2, 4),
        collationSupported = false,
        borderlessSupported = false
    )

    private fun fields(request: PrintSettingsRequest, support: PrintSettingsSupport = reported) =
        PrintSettingsValidator.validate(request, support).map { it.field }

    @Test
    fun aDefaultJobPassesEverything() {
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(), reported).isEmpty())
    }

    @Test
    fun anEmptySupportRefusesNothing() {
        val request = PrintSettingsRequest(
            paperSize = "Legal", quality = "High", resolution = "2400x600", mediaType = "Labels",
            inputTray = "Tray 5", duplex = "SHORT_EDGE", colorMode = "MONOCHROME"
        )
        assertTrue(PrintSettingsValidator.validate(request, PrintSettingsSupport()).isEmpty())
    }

    @Test
    fun copiesAreBoundedByThePrinter() {
        assertEquals(listOf("copies"), fields(PrintSettingsRequest(copies = 0)))
        assertEquals(listOf("copies"), fields(PrintSettingsRequest(copies = 200)))
        assertTrue(fields(PrintSettingsRequest(copies = 99)).isEmpty())
    }

    @Test
    fun aPageRangeMustBeAscendingAndInsideTheDocument() {
        assertNull(PrintSettingsValidator.pageRangeProblem("", 10))
        assertNull(PrintSettingsValidator.pageRangeProblem("1-3,5", 10))
        assertNull(PrintSettingsValidator.pageRangeProblem("7", null))
        assertEquals(listOf("pageRange"), fields(PrintSettingsRequest(pageRange = "5-2")))
        assertEquals(listOf("pageRange"), fields(PrintSettingsRequest(pageRange = "3,1")))
        assertEquals(listOf("pageRange"), fields(PrintSettingsRequest(pageRange = "0-2")))
        assertEquals(listOf("pageRange"), fields(PrintSettingsRequest(pageRange = "1-3,")))
        assertEquals(listOf("pageRange"), fields(PrintSettingsRequest(pageRange = "1-2-3")))
        assertTrue(PrintSettingsValidator.pageRangeProblem("9-11", 10) != null)
        assertNull(PrintSettingsValidator.pageRangeProblem("9-10", 10))
    }

    @Test
    fun paperSizeIsCheckedAgainstWhatThePrinterHas() {
        assertTrue(fields(PrintSettingsRequest(paperSize = "A4")).isEmpty())
        assertEquals(listOf("paperSize"), fields(PrintSettingsRequest(paperSize = "A3")))
    }

    @Test
    fun orientationIsTheAppsOwnSet() {
        assertEquals(listOf("orientation"), fields(PrintSettingsRequest(orientation = "SIDEWAYS")))
        assertTrue(fields(PrintSettingsRequest(orientation = "landscape")).isEmpty())
    }

    @Test
    fun colourModeIsRefusedWhenThePrinterIsMonochrome() {
        assertEquals(listOf("colorMode"), fields(PrintSettingsRequest(colorMode = "COLOR"), reported.copy(colorModes = setOf("Monochrome"))))
        assertEquals(listOf("colorMode"), fields(PrintSettingsRequest(colorMode = "SEPIA")))
    }

    @Test
    fun aDuplexEdgeWithoutDuplexIsRefused() {
        assertEquals(listOf("duplexEdge"), fields(PrintSettingsRequest(duplex = "NONE", duplexEdge = "LONG_EDGE")))
        assertTrue(fields(PrintSettingsRequest(duplex = "LONG_EDGE", duplexEdge = "LONG_EDGE")).isEmpty())
        assertEquals(listOf("duplexEdge"), fields(PrintSettingsRequest(duplexEdge = "TOP")))
    }

    @Test
    fun resolutionMustBeShapedLikeAResolution() {
        assertEquals(listOf("resolution"), fields(PrintSettingsRequest(resolution = "high")))
        assertEquals(listOf("resolution"), fields(PrintSettingsRequest(resolution = "300")))
        assertTrue(fields(PrintSettingsRequest(resolution = "600x600")).isEmpty())
    }

    @Test
    fun aScaleIsEitherADeviceKeywordOrAUserPercent() {
        assertTrue(fields(PrintSettingsRequest(scaling = "fit")).isEmpty())
        // §6.24: 100% is the document at its own size, which is a keyword the printer can be sent.
        assertTrue(fields(PrintSettingsRequest(scaling = "custom:100")).isEmpty())
        // Every other percentage has no attribute to travel in, so it is refused before the job.
        assertEquals(listOf("scaling"), fields(PrintSettingsRequest(scaling = "custom:125")))
        assertEquals(listOf("scaling"), fields(PrintSettingsRequest(scaling = "custom:0")))
        assertEquals(listOf("scaling"), fields(PrintSettingsRequest(scaling = "custom:1001")))
        assertEquals(listOf("scaling"), fields(PrintSettingsRequest(scaling = "stretch")))
    }

    @Test
    fun aRefusedCustomScaleIsKeyedWithThePercent() {
        val violation = PrintSettingsValidator
            .validate(PrintSettingsRequest(scaling = "custom:80"), reported)
            .single()
        assertEquals("scaling", violation.field)
        // 50.94: the screen words the key; the percent travels with it so the sentence can name it.
        assertEquals("CUSTOM_SCALE_PERCENT_REFUSED", violation.reason)
        assertEquals("80", violation.params["percent"])
    }

    @Test
    fun marginsAndPagesPerSheetAreBounded() {
        assertEquals(listOf("margins"), fields(PrintSettingsRequest(marginMm = -1.0)))
        assertEquals(listOf("margins"), fields(PrintSettingsRequest(marginMm = 60.0)))
        assertEquals(listOf("pagesPerSheet"), fields(PrintSettingsRequest(pagesPerSheet = 9)))
        assertTrue(fields(PrintSettingsRequest(pagesPerSheet = 4)).isEmpty())
        // With no report, the spec's own values apply.
        assertTrue(
            PrintSettingsValidator.validate(PrintSettingsRequest(pagesPerSheet = 9), PrintSettingsSupport()).isEmpty()
        )
        assertEquals(
            listOf("pagesPerSheet"),
            PrintSettingsValidator.validate(PrintSettingsRequest(pagesPerSheet = 5), PrintSettingsSupport()).map { it.field }
        )
    }

    @Test
    fun aSwitchThePrinterSaidNoToIsRefused() {
        // Collation reaches the printer now, but it is not a refusal: a preset that asks to collate on
        // a printer whose report listed no collated keyword is printed uncollated and the setup screen
        // says so. Borderless is still refused, because there the app cannot produce the page the
        // person asked for at all.
        assertTrue(fields(PrintSettingsRequest(collate = true)).isEmpty())
        assertEquals(listOf("borderless"), fields(PrintSettingsRequest(borderless = true)))
        // Unknown is not a no.
        assertTrue(
            PrintSettingsValidator.validate(
                PrintSettingsRequest(collate = true, borderless = true),
                PrintSettingsSupport()
            ).isEmpty()
        )
    }

    @Test
    fun traysAndFinishingAreCheckedAgainstTheNamedSets() {
        assertEquals(listOf("inputTray"), fields(PrintSettingsRequest(inputTray = "Tray 5")))
        assertTrue(fields(PrintSettingsRequest(inputTray = "manual feed")).isEmpty())
        assertEquals(listOf("outputBin"), fields(PrintSettingsRequest(outputBin = "Stapler")))
        assertEquals(listOf("finishing"), fields(PrintSettingsRequest(finishing = "Bind")))
    }

    @Test
    fun everyRefusalCarriesAKey() {
        val violations = PrintSettingsValidator.validate(
            PrintSettingsRequest(copies = 0, paperSize = "A3", quality = "Draft-ish"),
            reported
        )
        assertEquals(3, violations.size)
        assertTrue(violations.all { it.reason.isNotBlank() && Regex("[A-Z0-9_]+").matches(it.reason) })
    }
}
