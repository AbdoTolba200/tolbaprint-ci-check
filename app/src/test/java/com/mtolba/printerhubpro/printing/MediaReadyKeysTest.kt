package com.mtolba.printerhubpro.printing

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 31.3: the media the printer says is loaded right now. Same shape as the media-default keys:
 * one place for the key names, a writer and a reader that both go through it, and this test writes
 * through one and reads through the other so they cannot drift.
 */
class MediaReadyKeysTest {

    @Test
    fun a_list_written_through_the_writer_reads_back_through_the_reader() {
        val obj = JSONObject()
        writeReportedMediaReady(
            obj,
            listOf("iso_a4_210x297mm", "na_letter_8.5x11in"),
            1_700_000_000_000L
        )

        val read = reportedLoadedMedia(obj.toString())
        assertEquals(listOf("iso_a4_210x297mm", "na_letter_8.5x11in"), read.media)
        assertEquals(CapabilityKeys.SOURCE_IPP_GET_PRINTER_ATTRIBUTES, read.source)
        assertEquals(1_700_000_000_000L, read.verifiedAtMs)
        assertTrue(read.reported)
    }

    @Test
    fun an_empty_list_writes_no_key_and_reads_as_unreported() {
        val obj = JSONObject()
        writeReportedMediaReady(obj, listOf("  ", ""), 1_700_000_000_000L)

        assertFalse(obj.has(CapabilityKeys.IPP_MEDIA_READY))
        assertFalse(obj.has(CapabilityKeys.IPP_MEDIA_READY_SOURCE))
        assertFalse(reportedLoadedMedia(obj.toString()).reported)
    }

    @Test
    fun a_list_with_no_source_is_not_a_claim() {
        val sourceless = JSONObject()
            .put(CapabilityKeys.IPP_MEDIA_READY, JSONArray().put("iso_a4_210x297mm"))
            .toString()

        assertFalse(reportedLoadedMedia(sourceless).reported)
        assertFalse(reportedLoadedMedia("not json").reported)
        assertFalse(reportedLoadedMedia("").reported)
    }
}
