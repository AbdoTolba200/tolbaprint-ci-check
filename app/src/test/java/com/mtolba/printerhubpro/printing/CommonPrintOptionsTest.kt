package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec 7.1/7.2: the option list is built from the chosen printer's own report and the document. */
class CommonPrintOptionsTest {

    private val laser = PrintSettingsSupport(
        paperSizes = setOf("A4", "Letter"), colorModes = setOf("MONOCHROME"),
        duplexModes = setOf("NONE", "LONG_EDGE"), qualities = setOf("Normal"),
        inputTrays = setOf("Tray 1"), copiesMin = 1, copiesMax = 99
    )
    private val photo = PrintSettingsSupport(
        paperSizes = setOf("4x6", "A4"), colorModes = setOf("COLOR", "MONOCHROME"),
        duplexModes = setOf("NONE"), mediaTypes = setOf("Photo", "Plain"),
        resolutions = setOf("4800x1200"), pagesPerSheet = setOf(1, 2)
    )

    @Test
    fun onlyWhatThePrinterReportedIsOffered() {
        val r = CommonPrintOptions.build(laser)
        assertEquals(listOf("A4", "Letter"), r.paperSizes)
        assertEquals(listOf("MONOCHROME"), r.colorModes)
        assertEquals(listOf("Tray 1"), r.inputTrays)
        assertEquals(1, r.copiesMin)
        assertEquals(99, r.copiesMax)
    }

    @Test
    fun aSettingThePrinterDidNotReportIsNamedNotInvented() {
        val r = CommonPrintOptions.build(laser)
        assertTrue(r.mediaTypes.isEmpty())
        assertTrue(r.resolutions.isEmpty())
        assertTrue(r.pagesPerSheet.isEmpty())
        assertEquals(
            listOf("resolutions", "mediaTypes", "outputBins", "finishing", "scalingModes", "pagesPerSheet"),
            r.notReported
        )
    }

    @Test
    fun aPrinterThatReportedNothingOffersNothingAndSaysSo() {
        val r = CommonPrintOptions.build(PrintSettingsSupport())
        assertTrue(r.paperSizes.isEmpty() && r.colorModes.isEmpty() && r.duplexModes.isEmpty())
        assertEquals(11, r.notReported.size)
    }

    @Test
    fun twoPrintersGiveTwoDifferentScreens() {
        assertNotEquals(CommonPrintOptions.build(laser), CommonPrintOptions.build(photo))
        assertEquals(listOf("Photo", "Plain"), CommonPrintOptions.build(photo).mediaTypes)
        assertEquals(listOf("COLOR", "MONOCHROME"), CommonPrintOptions.build(photo).colorModes)
    }

    @Test
    fun aOnePageDocumentDropsTwoSidedButAnUnknownOneKeepsIt() {
        assertEquals(listOf("NONE"), CommonPrintOptions.build(laser, CommonPrintOptions.DocumentNeeds(duplexRelevant = false)).duplexModes)
        assertEquals(listOf("LONG_EDGE", "NONE"), CommonPrintOptions.build(laser, CommonPrintOptions.DocumentNeeds(duplexRelevant = true)).duplexModes)
        assertEquals(listOf("LONG_EDGE", "NONE"), CommonPrintOptions.build(laser).duplexModes)
    }

    @Test
    fun theSetupPayloadFilterKeepsSimplexAndAutoForAOnePageDocument() {
        val all = listOf("AUTO", "SIMPLEX", "DUPLEX_LONG", "DUPLEX_SHORT")
        assertEquals(listOf("AUTO", "SIMPLEX"), CommonPrintOptions.duplexFor(all, { it }, false))
        assertEquals(all, CommonPrintOptions.duplexFor(all, { it }, true))
        assertEquals(all, CommonPrintOptions.duplexFor(all, { it }, null))
    }
}
