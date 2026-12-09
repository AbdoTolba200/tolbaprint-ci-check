package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.network.ReaderLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.19: the four article options reach the paper.
 *
 * The renderer used to carry the page as four constants (A4 in points, a 48pt margin, 20pt title, 12pt body),
 * so a ReaderLayout the person chose could not change anything it printed. The page box, the margins and the
 * two type sizes now come from that layout, and this test pins the numbers the renderer draws with.
 *
 * WHY HERE AND NOT ON THE FILE: `android.graphics.pdf.PdfDocument` cannot start a page under Robolectric
 * (ArabicRenderArtifactTest.kt:21), so a JVM test cannot write a PDF to read back. That witness belongs to
 * the byte lane; what is proved here is the arithmetic the renderer consumes, and the renderer takes it as a
 * parameter, so a page that ignored the layout would have to ignore this object.
 *
 * The mutation that must make these fail: putting the constants back (the default page would stop following
 * pageWidthMm, marginMm and fontPt, and the first three tests fail on the numbers).
 */
class Row52_19ArticlePageLayoutTest {

    private val tolerance = 1.0f

    @Test
    fun `the default layout is the A4 page the constants described`() {
        val page = ArticlePageLayout.forLayout(ReaderLayout())!!
        // 210mm is 595.28pt and 297mm is 841.89pt: the old PAGE_W 595 / PAGE_H 842, now derived.
        assertEquals(595f, page.widthPt.toFloat(), tolerance)
        assertEquals(842f, page.heightPt.toFloat(), tolerance)
        // The old margin was 48pt; the default ReaderLayout asks for 15mm, which is 42.52pt.
        assertEquals(15f * ArticlePageLayout.PT_PER_MM, page.marginPt, 0.01f)
        assertEquals(11f, page.bodyTypePt, 0.01f)
        assertEquals(11f * ArticlePageLayout.TITLE_RATIO, page.titleTypePt, 0.01f)
        // And the old body size was 12pt: the default now asks for 11, which is a visible change, not a typo.
        assertTrue("the body type must come from fontPt", page.bodyTypePt != 12f)
    }

    @Test
    fun `a wider page widens the text box by exactly the difference`() {
        val a4 = ArticlePageLayout.forLayout(ReaderLayout(15, 11, 210))!!
        val a5 = ArticlePageLayout.forLayout(ReaderLayout(15, 11, 148))!!
        val expected = (210 - 148) * ArticlePageLayout.PT_PER_MM
        assertEquals(expected, a4.widthPt - a5.widthPt.toFloat(), tolerance)
        assertEquals(expected, a4.textBoxWidthPt - a5.textBoxWidthPt, tolerance)
    }

    @Test
    fun `a wider margin takes the box from both sides`() {
        val narrow = ArticlePageLayout.forLayout(ReaderLayout(15, 11, 210))!!
        val wide = ArticlePageLayout.forLayout(ReaderLayout(40, 11, 210))!!
        val expected = 2 * (40 - 15) * ArticlePageLayout.PT_PER_MM
        assertEquals(expected, narrow.textBoxWidthPt - wide.textBoxWidthPt, tolerance)
        assertEquals(expected, narrow.textBoxHeightPt - wide.textBoxHeightPt, tolerance)
    }

    @Test
    fun `the type size is the one that was asked for`() {
        val small = ArticlePageLayout.forLayout(ReaderLayout(15, 8, 210))!!
        val large = ArticlePageLayout.forLayout(ReaderLayout(15, 20, 210))!!
        assertEquals(8f, small.bodyTypePt, 0.01f)
        assertEquals(20f, large.bodyTypePt, 0.01f)
        assertEquals(20f * ArticlePageLayout.TITLE_RATIO, large.titleTypePt, 0.01f)
        assertTrue(large.titleTypePt > large.bodyTypePt)
    }

    @Test
    fun `a layout the engine refuses has no page to render`() {
        // ReaderLayout.valid is the engine's own rule; a page narrower than its margins would print blank.
        assertNull(ArticlePageLayout.forLayout(ReaderLayout(2, 11)))
        assertNull(ArticlePageLayout.forLayout(ReaderLayout(15, 30)))
        assertNull(ArticlePageLayout.forLayout(ReaderLayout(15, 11, 50)))
        assertNull(ArticlePageLayout.forLayout(ReaderLayout(40, 11, 130)))
    }

    @Test
    fun `an image is fitted to the box and capped by the room left on the page`() {
        val page = ArticlePageLayout.forLayout(ReaderLayout())!!
        // A 2:1 picture across the text box is half as tall as the box is wide.
        assertEquals(page.textBoxWidthPt / 2f, page.imageHeightPt(1000, 500, page.textBoxWidthPt, 800f), 0.01f)
        // A tall picture is capped at the room left rather than pushed off the page.
        assertEquals(100f, page.imageHeightPt(100, 1000, page.textBoxWidthPt, 100f), 0.01f)
        // No room, or a picture with no pixels, draws nothing: the caller moves to the next page.
        assertEquals(0f, page.imageHeightPt(100, 1000, page.textBoxWidthPt, 0f), 0.01f)
        assertEquals(0f, page.imageHeightPt(0, 0, page.textBoxWidthPt, 800f), 0.01f)
    }
}
