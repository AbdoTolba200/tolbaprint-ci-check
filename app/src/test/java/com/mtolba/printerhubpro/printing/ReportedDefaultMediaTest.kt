package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PaperSize
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 8.30 media-default. The capability JSON keys exist once, in [CapabilityKeys]; this test
 * writes a value through the writer and reads it back through the reader, so a key that drifts on
 * either side fails here instead of quietly turning a chosen size into the printer's default.
 */
class ReportedDefaultMediaTest {

    @Test
    fun a_value_written_through_the_writer_reads_back_through_the_reader() {
        val obj = JSONObject()
        writeReportedMediaDefault(obj, "na_letter_8.5x11in", "na_letter_8.5x11in", 1_700_000_000_000L)

        val read = reportedMediaDefault(obj.toString())
        assertEquals("na_letter_8.5x11in", read.media)
        assertEquals("na_letter_8.5x11in", read.mediaCol)
        assertEquals(CapabilityKeys.SOURCE_IPP_GET_PRINTER_ATTRIBUTES, read.source)
        assertEquals(1_700_000_000_000L, read.verifiedAtMs)
        assertTrue(read.reported)
    }

    @Test
    fun a_printer_that_reported_nothing_leaves_no_key_behind() {
        val obj = JSONObject().put("paperSizes", "[]")
        writeReportedMediaDefault(obj, "   ", "  ", 1_700_000_000_000L)

        assertFalse(obj.has(CapabilityKeys.IPP_MEDIA_DEFAULT))
        assertFalse(obj.has(CapabilityKeys.IPP_MEDIA_DEFAULT_SOURCE))
        assertFalse(reportedMediaDefault(obj.toString()).reported)
    }

    @Test
    fun a_default_with_no_source_is_not_a_claim() {
        // A value with no provenance cannot say who reported it, so it reads as absent rather
        // than as the printer's default.
        val json = JSONObject()
            .put(CapabilityKeys.IPP_MEDIA_DEFAULT, "iso_a4_210x297mm")
            .toString()
        assertFalse(reportedMediaDefault(json).reported)
        assertFalse(reportedMediaDefault("not json at all").reported)
        assertFalse(reportedMediaDefault("").reported)
    }

    @Test
    fun reported_tokens_map_through_one_table() {
        assertEquals(PaperSize.A4, paperSizeFromReportedToken("iso_a4_210x297mm"))
        assertEquals(PaperSize.LETTER, paperSizeFromReportedToken("na_letter_8.5x11in"))
        assertEquals(PaperSize.LEGAL, paperSizeFromReportedToken("na_legal_8.5x14in"))
        assertEquals(PaperSize.A5, paperSizeFromReportedToken("iso_a5_148x210mm"))
        assertNull(paperSizeFromReportedToken("jis_b5_182x257mm"))
    }

    /**
     * Proof one: with no media-default key, nothing is called the printer's default. The size the
     * setup starts on is the same one it starts on today, and it is marked as chosen or as
     * unreported, never as PRINTER_SAID.
     */
    @Test
    fun without_a_reported_default_nothing_is_called_the_printers_default() {
        val capabilitiesJson = JSONObject()
            .put("paperSizes", org.json.JSONArray().put("iso_a4_210x297mm"))
            .toString()
        val reported = reportedMediaDefault(capabilitiesJson)
        assertFalse(reported.reported)
        assertNull(paperSizeFromReportedToken(reported.media))

        // The current size is listed: it is kept, and it is a chosen size.
        val kept = resolvePaperSizeChoice(PaperSize.A4, listOf(PaperSize.A4, PaperSize.LETTER), null)
        assertEquals(PaperSize.A4, kept.size)
        assertEquals(PaperSizeProvenance.CHOSEN_FROM_REPORTED, kept.provenance)

        // It is not listed: the first listed size is taken, still as a chosen size.
        val first = resolvePaperSizeChoice(PaperSize.A5, listOf(PaperSize.A4, PaperSize.LETTER), null)
        assertEquals(PaperSize.A4, first.size)
        assertEquals(PaperSizeProvenance.CHOSEN_FROM_REPORTED, first.provenance)

        // Nothing is listed: the current size stays, marked unreported.
        val nothing = resolvePaperSizeChoice(PaperSize.A5, emptyList(), null)
        assertEquals(PaperSize.A5, nothing.size)
        assertEquals(PaperSizeProvenance.NOT_REPORTED, nothing.provenance)
    }

    /**
     * Proof two: a reported default that is not in the printer's supported list still comes through
     * as that default, marked as reported. It is not swapped for a supported size.
     */
    @Test
    fun a_reported_default_outside_the_supported_list_is_still_the_default() {
        val obj = JSONObject()
        writeReportedMediaDefault(obj, "na_legal_8.5x14in", "", 1_700_000_000_000L)
        val read = reportedMediaDefault(obj.toString())
        assertTrue(read.reported)
        assertEquals("", read.mediaCol)
        val printerDefault = paperSizeFromReportedToken(read.media)
        assertEquals(PaperSize.LEGAL, printerDefault)

        // The user's current size is one the printer lists, so it stays and the default is not
        // claimed for it.
        val kept = resolvePaperSizeChoice(PaperSize.A4, listOf(PaperSize.A4), printerDefault)
        assertEquals(PaperSize.A4, kept.size)
        assertEquals(PaperSizeProvenance.CHOSEN_FROM_REPORTED, kept.provenance)

        // Nothing chosen yet: the printer's default is used and marked as the printer's.
        val reported = resolvePaperSizeChoice(PaperSize.UNKNOWN, listOf(PaperSize.A4), printerDefault)
        assertEquals(PaperSize.LEGAL, reported.size)
        assertEquals(PaperSizeProvenance.PRINTER_SAID, reported.provenance)
    }
}
