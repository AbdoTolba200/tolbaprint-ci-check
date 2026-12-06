package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 6.3: the printer's own media keywords become framework sizes without a four-name cap.
 *
 * Robolectric because the result is a real android.print.PrintAttributes.MediaSize, whose named
 * constants are framework objects. What this does not prove: that a printer accepts the size it
 * advertised.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReportedMediaSizesTest {

    @Test
    fun `a self-describing millimetre keyword becomes that exact size`() {
        val size = ReportedMediaSizes.resolve("iso_b5_176x250mm")!!
        // 176 mm = 6929 mils, 250 mm = 9843 mils (1 in = 25.4 mm = 1000 mils).
        assertEquals(6929, size.widthMils)
        assertEquals(9843, size.heightMils)
        // MediaSize has no getLabel(): the keyword itself is the id, which is what identifies it.
        assertEquals("iso_b5_176x250mm", size.id)
    }

    @Test
    fun `a self-describing inch keyword becomes that exact size`() {
        val size = ReportedMediaSizes.resolve("na_executive_7.25x10.5in")!!
        assertEquals(7250, size.widthMils)
        assertEquals(10500, size.heightMils)
    }

    @Test
    fun `the app's canonical names still resolve`() {
        assertEquals("ISO_A4", ReportedMediaSizes.resolve("A4")!!.id)
        assertEquals("NA_LETTER", ReportedMediaSizes.resolve("letter")!!.id)
    }

    @Test
    fun `a keyword that says nothing about its size resolves to nothing`() {
        assertNull(ReportedMediaSizes.resolve("custom-media"))
        assertNull(ReportedMediaSizes.resolve(""))
        assertNull(ReportedMediaSizes.resolve("iso_b5_0x0mm"))
    }

    @Test
    fun `the stored keywords are read verbatim, and an older row has none`() {
        val json = """{"ippMediaKeywordsReported":["iso_a4_210x297mm","iso_b5_176x250mm"]}"""
        assertEquals(
            listOf("iso_a4_210x297mm", "iso_b5_176x250mm"),
            ReportedMediaSizes.storedKeywords(json)
        )
        // A row written before this key existed: no list, so the caller falls back to its four
        // canonical names. Nothing stored is rewritten to make that happen.
        assertNull(ReportedMediaSizes.storedKeywords("""{"ippMinMarginMm":5}"""))
        assertNull(ReportedMediaSizes.storedKeywords(""))
    }

    @Test
    fun `the reported attributes are split into keywords in reported order`() {
        val attributes = listOf("media-supported" to "[iso_a4_210x297mm na_letter_8.5x11in]")
        assertEquals(
            listOf("iso_a4_210x297mm", "na_letter_8.5x11in"),
            ReportedMediaSizes.keywordsFrom(attributes)
        )
        assertNull(ReportedMediaSizes.keywordsFrom(listOf("media-ready" to "iso_a4_210x297mm")))
    }
}
