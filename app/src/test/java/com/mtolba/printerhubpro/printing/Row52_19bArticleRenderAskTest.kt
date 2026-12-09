package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.network.ReaderLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.19b: the page width the person chose reaches the file, not only the estimate.
 *
 * The defect: `renderArticleToPdf` took a title and the paragraphs and nothing else, so the host laid every
 * article out on its default page. `pageWidthMm` existed, `ArticleExtractor.estimatePages` used it, and the
 * renderer never saw it - so the card could show a page count for a page the PDF would never have.
 *
 * The witness here is the page box the renderer starts its page with, computed by the same function the
 * renderer uses ([ArticlePageLayout.forLayout]) from the layout the call actually carried. At the head there
 * is no such path: the op passes no layout at all, so a call asking for 150mm is printed on 595pt.
 *
 * WHY NOT THE PDF BYTES: `android.graphics.pdf.PdfDocument` cannot start a page under Robolectric
 * (ArabicRenderArtifactTest.kt:21), so a JVM test cannot write a PDF to read its MediaBox back. That witness
 * is the instrumented lane's. What is proved here is that the number arrives at the renderer and what page it
 * makes, plus the refusals, which are the part a wrong implementation would silently get wrong by printing A4.
 *
 * The mutations that must make these fail: dropping the three arguments from [ArticleRenderAsk.of]; falling
 * back to the default page when a layout is invalid instead of refusing; reading only the width and not the
 * margin or the type size; and rendering on a call that has no text.
 */
class Row52_19bArticleRenderAskTest {

    private val tolerance = 0.5f

    private fun args(vararg pairs: Pair<String, Any?>): Map<String, Any?> = mapOf(*pairs)

    private fun text(vararg paragraphs: String): Pair<String, Any?> =
        "paragraphs" to paragraphs.toList()

    @Test
    fun `the width the person chose decides the page the file is laid out on`() {
        val ask = ArticleRenderAsk.of(args(text("body"), "pageWidthMm" to 150))
        assertTrue(ask is ArticleRenderAsk.Render)
        val request = (ask as ArticleRenderAsk.Render).request
        assertEquals(150, request.layout.pageWidthMm)
        val page = ArticlePageLayout.forLayout(request.layout)!!
        // 150mm in points: 150 * 72 / 25.4 = 425.19..., which is the MediaBox width the file gets.
        assertEquals(425, page.widthPt)
        assertFalse("the A4 width is the defect this row closes", page.widthPt == 595)
        // Only the width moved: the page is still A4 tall.
        assertEquals(842, page.heightPt)
    }

    @Test
    fun `a call that sends no page settings prints the A4 page it printed before`() {
        val ask = ArticleRenderAsk.of(args(text("body")))
        assertTrue(ask is ArticleRenderAsk.Render)
        val layout = (ask as ArticleRenderAsk.Render).request.layout
        assertEquals(ReaderLayout(), layout)
        val page = ArticlePageLayout.forLayout(layout)!!
        assertEquals(595, page.widthPt)
        assertEquals(842, page.heightPt)
    }

    @Test
    fun `the margin and the type size travel with the width`() {
        val ask = ArticleRenderAsk.of(
            args(text("body"), "marginMm" to 25, "fontPt" to 18, "pageWidthMm" to 148)
        )
        val request = (ask as ArticleRenderAsk.Render).request
        assertEquals(25, request.layout.marginMm)
        assertEquals(18, request.layout.fontPt)
        val page = ArticlePageLayout.forLayout(request.layout)!!
        // 25mm of margin on each side, and the body type at the size asked for.
        assertEquals(25 * 72f / 25.4f, page.marginPt, tolerance)
        assertEquals(18f, page.bodyTypePt, tolerance)
    }

    @Test
    fun `a layout the engine would refuse is refused, not printed at A4`() {
        // 50mm is outside ReaderLayout.valid. Printing it on A4 would answer a narrower page with a wider one.
        val ask = ArticleRenderAsk.of(args(text("body"), "pageWidthMm" to 50))
        assertTrue(ask is ArticleRenderAsk.Refuse)
        assertEquals(ArticleRenderAsk.BAD_LAYOUT, (ask as ArticleRenderAsk.Refuse).reason)
        assertNull(ArticleRenderAsk.layoutFrom(args(text("body"), "pageWidthMm" to 50)))
    }

    @Test
    fun `a number that is not a number is refused`() {
        val ask = ArticleRenderAsk.of(args(text("body"), "pageWidthMm" to "150"))
        assertTrue(ask is ArticleRenderAsk.Refuse)
        assertEquals(ArticleRenderAsk.BAD_LAYOUT, (ask as ArticleRenderAsk.Refuse).reason)
    }

    @Test
    fun `a whole number sent as a decimal is read as that number`() {
        // A channel can hand 150.0 to an Int argument; that is a width, not a refusal.
        val layout = ArticleRenderAsk.layoutFrom(args(text("body"), "pageWidthMm" to 150.0))
        assertNotNull(layout)
        assertEquals(150, layout!!.pageWidthMm)
    }

    @Test
    fun `a call with no text is refused before any layout is looked at`() {
        val ask = ArticleRenderAsk.of(args("pageWidthMm" to 150))
        assertTrue(ask is ArticleRenderAsk.Refuse)
        assertEquals(ArticleRenderAsk.NO_TEXT, (ask as ArticleRenderAsk.Refuse).reason)
        // Blank paragraphs are not text either.
        val blank = ArticleRenderAsk.of(args(text("   ", ""), "pageWidthMm" to 150))
        assertEquals(ArticleRenderAsk.NO_TEXT, (blank as ArticleRenderAsk.Refuse).reason)
    }

    @Test
    fun `the handler hands the renderer the page the call asked for`() {
        // The control on the same entry point: this asserts the renderer ran AND what it was handed, so an
        // implementation that always refused would fail here, and one that always rendered would fail the two
        // refusal cases above.
        var handed: ArticleRenderRequest? = null
        var calls = 0
        val reply = ArticleRenderBridge.handle(args(text("body"), "pageWidthMm" to 150)) { request ->
            calls++
            handed = request
            ArticleRenderReply("/tmp/article.pdf", 4)
        }
        assertEquals(1, calls)
        assertEquals(true, reply["ok"])
        assertEquals("/tmp/article.pdf", reply["outputPath"])
        assertEquals(4, reply["pages"])
        assertEquals(150, handed!!.layout.pageWidthMm)
    }

    @Test
    fun `a call that cannot be honoured never reaches the renderer`() {
        // A layout the engine refuses, with text present: the handler must answer with the reason and draw
        // nothing. This is the other half of the control above.
        var calls = 0
        val refused = ArticleRenderBridge.handle(args(text("body"), "pageWidthMm" to 50)) { _ ->
            calls++
            ArticleRenderReply("/tmp/article.pdf", 1)
        }
        assertEquals(0, calls)
        assertEquals(false, refused["ok"])
        assertEquals(ArticleRenderAsk.BAD_LAYOUT, refused["reason"])

        val noText = ArticleRenderBridge.handle(args("pageWidthMm" to 150)) { _ ->
            calls++
            ArticleRenderReply("/tmp/article.pdf", 1)
        }
        assertEquals(0, calls)
        assertEquals(false, noText["ok"])
        assertEquals(ArticleRenderAsk.NO_TEXT, noText["reason"])
    }
}
