package com.mtolba.printerhubpro.printing

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.26: the millimetres a margin needs come from the row, not from the submit path.
 *
 * The engine has to put the chosen paper's size inside media-col when a margin is set, because IPP does
 * not allow the media keyword and media-col on one job. That size has exactly one source: what the
 * printer reported, written where the capability reply was parsed. These tests pin the write, the
 * lookup's order, and the silence - a row with nothing for this paper must answer nothing, so the
 * submit path refuses with MARGIN_NEEDS_MEDIA_SIZE instead of inventing 210x297.
 */
class Row34_26MediaMillimetresTest {

    private val a4 = MediaSizeMillimetres("iso_a4_210x297mm", 210, 297)
    private val letter = MediaSizeMillimetres("na_letter_8.5x11in", 216, 279)

    @Test
    fun `the reported sizes are stored with their millimetres and other keys are untouched`() {
        val existing = JSONObject().put("ippMediaKeywordsReported", "iso_a4_210x297mm").toString()
        val written = ReportedMediaSizes.withMillimetres(existing, listOf(a4, letter), at = 1_700_000_000_000)!!
        val row = JSONObject(written)
        // The keywords the row already carried stay: this key adds millimetres, it does not replace them.
        assertEquals("iso_a4_210x297mm", row.getString("ippMediaKeywordsReported"))
        val sizes = row.getJSONArray(ReportedMediaSizes.MILLIMETRES_KEY)
        assertEquals(2, sizes.length())
        assertEquals("iso_a4_210x297mm", sizes.getJSONObject(0).getString("keyword"))
        assertEquals(210, sizes.getJSONObject(0).getInt("widthMm"))
        assertEquals(297, sizes.getJSONObject(0).getInt("heightMm"))
        assertEquals(216, sizes.getJSONObject(1).getInt("widthMm"))
    }

    @Test
    fun `nothing reported writes nothing, so silence never erases a true size`() {
        assertNull(ReportedMediaSizes.withMillimetres("{}", emptyList(), at = 1))
    }

    @Test
    fun `the lookup takes the printers own keyword first and the apps name second`() {
        val row = ReportedMediaSizes.withMillimetres("{}", listOf(a4, letter), at = 1)!!
        assertEquals(a4, ReportedMediaSizes.millimetres(row, wire = "iso_a4_210x297mm"))
        // The app's own name for the same paper, when the wire keyword is blank.
        assertEquals(a4, ReportedMediaSizes.millimetres(row, wire = "", fallback = "A4"))
        // The wire keyword wins when both are present, even when the fallback names another paper.
        assertEquals(letter, ReportedMediaSizes.millimetres(row, wire = "na_letter_8.5x11in", fallback = "A4"))
    }

    @Test
    fun `a paper the row has nothing for answers nothing rather than a default`() {
        val row = ReportedMediaSizes.withMillimetres("{}", listOf(a4), at = 1)!!
        assertNull(ReportedMediaSizes.millimetres(row, wire = "custom_100x150mm"))
        assertNull(ReportedMediaSizes.millimetres(row, wire = "A3"))
        // A row written before this key existed answers nothing too: an old row is not a licence to guess.
        assertNull(ReportedMediaSizes.millimetres("{\"ippMediaKeywordsReported\":\"iso_a4_210x297mm\"}", "iso_a4_210x297mm"))
        assertNull(ReportedMediaSizes.millimetres("", "iso_a4_210x297mm"))
    }

    @Test
    fun `the reply's own array is the source, and a size without dimensions is dropped`() {
        val reply = JSONObject().put("ok", true).put(
            "capabilities",
            JSONObject().put(
                "supportedMediaSizes",
                org.json.JSONArray().apply {
                    put(JSONObject().put("name", "iso_a4_210x297mm").put("widthMm", 210).put("heightMm", 297))
                    put(JSONObject().put("name", "custom_100x150mm"))
                    put(JSONObject().put("name", "iso_a5_148x210mm").put("widthMm", 148).put("heightMm", 210))
                }
            )
        ).toString()
        val sizes = ReportedMediaSizes.millimetresFromReply(reply)
        assertEquals(2, sizes.size)
        assertEquals("iso_a4_210x297mm", sizes[0].keyword)
        assertTrue(sizes.none { it.keyword == "custom_100x150mm" })

        val row = ReportedMediaSizes.withMillimetres("{}", sizes, at = 1)!!
        assertEquals(210, ReportedMediaSizes.millimetres(row, "iso_a4_210x297mm")!!.widthMm)
        assertNull(ReportedMediaSizes.millimetres(row, "custom_100x150mm"))
        assertTrue(ReportedMediaSizes.millimetresFromReply("not json").isEmpty())
        assertTrue(ReportedMediaSizes.millimetresFromReply("{\"ok\":false}").isEmpty())
    }

    @Test
    fun `a size with no dimensions is not an answer`() {
        val row = ReportedMediaSizes.withMillimetres(
            "{}",
            listOf(MediaSizeMillimetres("custom_100x150mm", 0, 0), a4),
            at = 1
        )!!
        // The zero-sized row was not stored at all, so the paper it named is a paper with nothing.
        assertTrue(row.contains("iso_a4_210x297mm"))
        assertNull(ReportedMediaSizes.millimetres(row, wire = "custom_100x150mm"))
    }
}
