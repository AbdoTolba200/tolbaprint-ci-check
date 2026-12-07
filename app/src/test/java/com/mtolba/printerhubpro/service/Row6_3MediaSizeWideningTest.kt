package com.mtolba.printerhubpro.service

import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 6.3: the system dialog offers the paper the printer reported, not four names.
 *
 * Two halves, and the second is the one that makes the first safe to ship:
 *  - a row that stored the printer's own keywords advertises B5 and A3, which the four-name list
 *    could never express, and a keyword that says nothing about its size is not advertised;
 *  - a row written before that storage existed keeps exactly its four canonical names, so no
 *    existing printer loses a capability and no stored row is rewritten to make this work.
 *
 * What this does not prove: that a printer accepts a size it advertised, or that the framework
 * lays the page out correctly at it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row6_3MediaSizeWideningTest {

    private fun printer(capabilitiesJson: String, sizes: String = "A4,LETTER") = PrinterDevice(
        id = "p1",
        name = "HP LaserJet Pro",
        ip = "192.168.1.50",
        supportedPaperSizes = sizes,
        capabilitiesJson = capabilitiesJson
    )

    private fun service(): TolbaPrintPrintService =
        Robolectric.buildService(TolbaPrintPrintService::class.java).create().get()

    private val reported = """{"ippMediaKeywordsReported":["iso_a4_210x297mm","iso_b5_176x250mm","iso_a3_297x420mm"]}"""

    @Test
    fun `a row with reported keywords advertises the sizes the four names cannot express`() {
        val tokens = PrintServiceMapping.advertisedMediaSizeTokens(printer(reported))
        assertEquals(listOf("iso_a4_210x297mm", "iso_b5_176x250mm", "iso_a3_297x420mm"), tokens)
        assertTrue(PrintServiceMapping.includePrinterInSession(printer(reported)))
    }

    @Test
    fun `an older row without the stored keywords still advertises its canonical names`() {
        val tokens = PrintServiceMapping.advertisedMediaSizeTokens(printer("""{"ippMinMarginMm":5}"""))
        assertEquals(listOf("A4", "LETTER"), tokens)
        assertTrue(PrintServiceMapping.includePrinterInSession(printer("""{"ippMinMarginMm":5}""")))
    }

    @Test
    fun `a keyword that says nothing about its size is not advertised`() {
        val json = """{"ippMediaKeywordsReported":["custom-media","iso_a4_210x297mm"]}"""
        assertEquals(listOf("iso_a4_210x297mm"), PrintServiceMapping.advertisedMediaSizeTokens(printer(json)))
    }

    @Test
    fun `every advertised size comes home as a size, named or carried as its own keyword`() {
        // The rule behind the widening: the dialog's answer comes home through
        // mapFrameworkMediaSizeId, and null there is read as "the dialog did not specify", so an
        // offered size must never come home as null. A size the enum can name comes home as that
        // name; one it cannot (government letter, a custom width) comes home as UNKNOWN and travels
        // as the printer's own keyword in PrintPayload.paperSizeWire.
        val json = """{"ippMediaKeywordsReported":["iso_a4_210x297mm","na_letter_8.5x11in","na_legal_8.5x14in","iso_a5_148x210mm","iso_a3_297x420mm","iso_b5_176x250mm","na_ledger_11x17in","na_govt-letter_8x10.5in","custom_max_18x36in","custom_100x150mm"]}"""
        val tokens = PrintServiceMapping.advertisedMediaSizeTokens(printer(json))
        // Nine of the ten: the bare "custom_100x150mm" is not a name PWG 5101.1 5.1.1 produces, so
        // the job cannot ask for it and the dialog is not offered it.
        assertEquals(9, tokens.size)
        for (token in tokens) {
            assertNotNull(
                "$token is offered to the dialog but comes home as no size at all",
                PrintServiceMapping.mapFrameworkMediaSizeId(token)
            )
        }
        assertEquals(PaperSize.A4, PrintServiceMapping.mapFrameworkMediaSizeId("iso_a4_210x297mm"))
        assertEquals(PaperSize.A3, PrintServiceMapping.mapFrameworkMediaSizeId("iso_a3_297x420mm"))
        assertEquals(PaperSize.B5, PrintServiceMapping.mapFrameworkMediaSizeId("iso_b5_176x250mm"))
        assertEquals(PaperSize.LEDGER, PrintServiceMapping.mapFrameworkMediaSizeId("na_ledger_11x17in"))
        // Government letter is 8x10.5in, a PWG size of its own, and is never sent as 8.5x11in.
        assertEquals(PaperSize.UNKNOWN, PrintServiceMapping.mapFrameworkMediaSizeId("na_govt-letter_8x10.5in"))
        assertEquals(PaperSize.UNKNOWN, PrintServiceMapping.mapFrameworkMediaSizeId("custom_max_18x36in"))
        // A custom size with no size-name part is not a keyword, so it is not offered and not sent.
        assertEquals(null, PrintServiceMapping.mapFrameworkMediaSizeId("custom_100x150mm"))
        assertFalse(tokens.contains("custom_100x150mm"))
    }

    @Test
    fun `a printer whose only reported sizes are unusable is not offered at all`() {
        val json = """{"ippMediaKeywordsReported":["custom-media"]}"""
        assertFalse(PrintServiceMapping.includePrinterInSession(printer(json, sizes = "")))
    }

    @Test
    fun `the framework printer carries the reported sizes, with the reported default`() {
        val snapshot = PrintServiceMapping.toSessionSnapshot(printer(reported), System.currentTimeMillis())
        val caps = service().toFrameworkPrinter(snapshot).capabilities!!
        assertEquals(
            listOf("iso_a4_210x297mm", "iso_b5_176x250mm", "iso_a3_297x420mm"),
            caps.mediaSizes.map { it.id }
        )
        // The default falls to the first reported size when the stored default names none of them.
        assertEquals("iso_a4_210x297mm", caps.defaults.mediaSize!!.id)
        assertEquals(6929, caps.mediaSizes[1].widthMils)
    }

    @Test
    fun `an older row still reaches the framework printer with its canonical sizes`() {
        val snapshot = PrintServiceMapping.toSessionSnapshot(
            printer("""{"ippMinMarginMm":5}""", sizes = "A4,LETTER,LEGAL,A5"),
            System.currentTimeMillis()
        )
        val caps = service().toFrameworkPrinter(snapshot).capabilities!!
        assertEquals(listOf("ISO_A4", "NA_LETTER", "NA_LEGAL", "ISO_A5"), caps.mediaSizes.map { it.id })
    }
}
