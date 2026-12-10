package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §32.5. Expected codes and fixes are written by hand from what each printer limit means. */
class PrintCompatibilityTest {

    private val settings = PrintSettings(
        printerName = "P", trayName = "Tray 1", mediaSize = "A4", mediaType = "عادي",
        colour = PrintColour.COLOUR, quality = PrintQuality.NORMAL, duplex = true, staple = true, copies = 5
    )

    private fun codes(caps: PrinterCaps, facts: DocumentFacts = DocumentFacts(totalPages = 3), s: PrintSettings = settings) =
        PrintCompatibility.check(s, caps, facts).map { it.code }

    @Test
    fun `unknown capabilities produce no findings`() {
        assertEquals(emptyList<String>(), codes(PrinterCaps()))
    }

    @Test
    fun `a mono printer rejects a colour job and offers mono`() {
        val found = PrintCompatibility.check(settings, PrinterCaps(colour = false), DocumentFacts(totalPages = 3))
        assertEquals(listOf("COLOUR_UNSUPPORTED"), found.map { it.code })
        assertTrue(found[0].blocking)
        assertTrue(found[0].fix.contains("أبيض وأسود"))
    }

    @Test
    fun `a printer without duplex rejects duplex`() {
        assertEquals(listOf("DUPLEX_UNSUPPORTED"), codes(PrinterCaps(duplex = false)))
    }

    @Test
    fun `a printer without a stapler rejects staple`() {
        assertEquals(listOf("STAPLE_UNSUPPORTED"), codes(PrinterCaps(staple = false)))
    }

    /**
     * 32.5: the guard has to be able to ALLOW, not only refuse. Before the capability payload carried
     * finishings there was no build in which this could pass, because nothing ever set staple = true.
     */
    @Test
    fun `a printer that reported a stapler allows staple`() {
        assertEquals(emptyList<String>(), codes(PrinterCaps(staple = true)))
    }

    @Test
    fun `a size outside the list is rejected and the fix names the sizes`() {
        val found = PrintCompatibility.check(settings, PrinterCaps(mediaSizes = listOf("A5", "Letter")), DocumentFacts(totalPages = 3))
        assertEquals(listOf("MEDIA_SIZE_UNSUPPORTED"), found.map { it.code })
        assertTrue(found[0].fix.contains("A5"))
        assertTrue(found[0].fix.contains("Letter"))
    }

    @Test
    fun `size matching ignores case`() {
        assertEquals(emptyList<String>(), codes(PrinterCaps(mediaSizes = listOf("a4"))))
    }

    @Test
    fun `an unknown tray is rejected`() {
        assertEquals(listOf("TRAY_UNKNOWN"), codes(PrinterCaps(trays = listOf("Tray 2", "Bypass"))))
    }

    @Test
    fun `copies above the printer limit are reported with the limit`() {
        val found = PrintCompatibility.check(settings, PrinterCaps(maxCopies = 3), DocumentFacts(totalPages = 3))
        assertEquals(listOf("COPIES_ABOVE_LIMIT"), found.map { it.code })
        assertTrue(found[0].message.contains("3"))
        assertTrue(found[0].message.contains("5"))
    }

    @Test
    fun `colour pages sent to mono are a non blocking warning`() {
        val mono = settings.copy(colour = PrintColour.MONO)
        val found = PrintCompatibility.check(mono, PrinterCaps(), DocumentFacts(totalPages = 4, colourPages = 2))
        assertEquals(listOf("COLOUR_CONTENT_TO_MONO"), found.map { it.code })
        assertFalse(found[0].blocking)
    }

    @Test
    fun `a file in A5 on A4 paper is a non blocking warning`() {
        val found = PrintCompatibility.check(settings, PrinterCaps(), DocumentFacts(totalPages = 2, pageSizes = listOf("A5")))
        assertEquals(listOf("FILE_SIZE_DIFFERS_FROM_PAPER"), found.map { it.code })
        assertFalse(found[0].blocking)
    }

    @Test
    fun `an unclassified page size is not a mismatch`() {
        assertEquals(emptyList<String>(), codes(PrinterCaps(), DocumentFacts(totalPages = 2, pageSizes = listOf(UNKNOWN_PAGE_SIZE))))
    }
}
