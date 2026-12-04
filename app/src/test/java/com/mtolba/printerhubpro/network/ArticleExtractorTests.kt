package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val LONG = "هذه فقرة طويلة من المقال تحتوي على نص حقيقي يكفي ليكون محتوى مقروءًا للقارئ في الصفحة. ".repeat(3)

private fun page(body: String, head: String = "") =
    "<html><head><title>Site</title>$head</head><body>$body</body></html>"

private val ARTICLE = page(
    """
    <header><nav><a href="/">Home</a><a href="/x">Menu item</a></nav></header>
    <div class="ad-banner">BUY NOW ads</div>
    <aside class="sidebar">Related links sidebar</aside>
    <article>
      <h1>عنوان المقال</h1>
      <p>$LONG</p>
      <img src="https://x.test/a.jpg" alt="صورة">
      <p>$LONG</p>
      <p>$LONG</p>
    </article>
    <div id="cookie-consent">Accept cookies</div>
    <footer>Copyright footer text</footer>
    <script>var x = '<p>script text</p>';</script>
    """
)

private fun article(html: String, o: ArticleOptions = ArticleOptions()) = ArticleExtractor.extract(html, o) as ArticleResult.Article
private fun texts(a: ArticleResult.Article) = a.blocks.map { b ->
    when (b) { is ArticleBlock.Heading -> b.text; is ArticleBlock.Paragraph -> b.text; is ArticleBlock.Image -> "[img]" }
}

class Row52_17WebPageNoiseTest {
    @Test
    fun adsMenusSidebarsCookieBannersFootersAndScriptsAreNotInTheOutput() {
        val joined = texts(article(ARTICLE)).joinToString(" ")
        for (noise in listOf("BUY NOW", "Menu item", "sidebar", "Accept cookies", "Copyright", "script text")) {
            assertFalse(noise, joined.contains(noise))
        }
    }
}

class Row52_18MainContentOnlyReaderViewTest {
    @Test
    fun onlyTheArticleBodyAndItsTitleRemain() {
        val a = article(ARTICLE)
        assertEquals("عنوان المقال", a.title)
        assertEquals(ArticleBlock.Heading(1, "عنوان المقال"), a.blocks.first())
        assertEquals(3, a.blocks.count { it is ArticleBlock.Paragraph })
    }

    @Test
    fun withoutAnArticleTagShortMenuLikeLinesAreStillDropped() {
        val html = page("<div><p>Home</p><p>About</p><p>$LONG</p><p>$LONG</p></div>")
        val a = article(html)
        assertEquals(2, a.blocks.size)
    }
}

class Row52_19ImagesLayoutAndHeadersTest {
    @Test
    fun imagesAreIncludedOnlyWhenAsked() {
        assertEquals(0, article(ARTICLE).blocks.count { it is ArticleBlock.Image })
        val with = article(ARTICLE, ArticleOptions(includeImages = true))
        assertEquals(ArticleBlock.Image("https://x.test/a.jpg", "صورة"), with.blocks.single { it is ArticleBlock.Image })
    }

    @Test
    fun layoutOutsideTheRangeIsInvalid() {
        assertTrue(ReaderLayout(15, 11).valid)
        assertFalse(ReaderLayout(2, 11).valid)
        assertFalse(ReaderLayout(15, 30).valid)
        assertTrue(ReaderLayout(15, 11, 148).valid)
        assertFalse(ReaderLayout(15, 11, 50).valid)
        assertFalse(ReaderLayout(40, 11, 130).valid)
    }

    @Test
    fun headerAndFooterTextNeverReachTheOutput() {
        val joined = texts(article(ARTICLE)).joinToString(" ")
        assertFalse(joined.contains("Home"))
        assertFalse(joined.contains("footer"))
    }
}

class Row52_20PageCountBeforeConfirmTest {
    @Test
    fun theEstimateIsFlaggedAsAnEstimateAndGrowsWithBiggerTypeAndMargins() {
        val a = article(ARTICLE)
        val base = ArticleExtractor.estimatePages(a, ReaderLayout(15, 11), false)!!
        assertTrue(base.estimated)
        assertTrue(base.pages >= 1)
        val big = ArticleExtractor.estimatePages(a, ReaderLayout(40, 20), false)!!
        assertTrue(big.pages >= base.pages)
        assertNull(ArticleExtractor.estimatePages(a, ReaderLayout(1, 11), false))
        val narrow = ArticleExtractor.estimatePages(a, ReaderLayout(15, 11, 105), false)!!
        assertTrue(narrow.pages >= base.pages)
    }
}

class Row52_21NoBypassOfLoginOrPaywallTest {
    @Test
    fun authAndPaymentStatusesAreRefusedBeforeAnyHtmlIsRead() {
        assertEquals(ArticleRefusal.LOGIN_REQUIRED, ArticleExtractor.refusalForStatus(401))
        assertEquals(ArticleRefusal.LOGIN_REQUIRED, ArticleExtractor.refusalForStatus(403))
        assertEquals(ArticleRefusal.PAYWALL, ArticleExtractor.refusalForStatus(402))
        assertNull(ArticleExtractor.refusalForStatus(200))
    }

    @Test
    fun aSignInPageIsRefused() {
        val html = page("""<form><input type="password" name="p"><button>Sign in</button></form><p>Please sign in to read.</p>""")
        assertEquals(ArticleResult.Refused(ArticleRefusal.LOGIN_REQUIRED), ArticleExtractor.extract(html))
    }

    @Test
    fun aPaywalledStubIsRefusedButAFullArticleWithAPaywallClassIsNot() {
        val stub = page("""<article class="paywall"><h1>T</h1><p>${LONG}</p></article>""")
        assertEquals(ArticleResult.Refused(ArticleRefusal.PAYWALL), ArticleExtractor.extract(stub))
        val full = page("""<article class="paywall"><h1>T</h1>${"<p>$LONG</p>".repeat(8)}</article>""")
        assertTrue(ArticleExtractor.extract(full) is ArticleResult.Article)
    }
}

class Row52_22ExtractionFailureMessageTest {
    @Test
    fun aPageWithNoReadableTextIsRefusedWithAMessageNotPrintedBlank() {
        val r = ArticleExtractor.extract(page("<div><img src=\"a.jpg\"></div><script>app()</script>"))
        assertEquals(ArticleResult.Refused(ArticleRefusal.NO_CONTENT), r)
        assertTrue(ArticleRefusal.NO_CONTENT.messageAr.isNotBlank())
    }

    @Test
    fun brokenMarkupNeverThrows() {
        val r = ArticleExtractor.extract("<p>unclosed <b>tag <<< >> & &#xyz; <article>")
        assertNotNull(r)
    }
}

class Row52_23ArticleAcceptanceTest {
    @Test
    fun aRealisticArticleKeepsItsTextWithAReasonablePageCount() {
        val a = article(ARTICLE)
        assertTrue(a.textChars >= ArticleExtractor.MIN_TEXT_CHARS)
        val pages = ArticleExtractor.estimatePages(a, ReaderLayout(), false)!!.pages
        assertTrue(pages in 1..3)
    }

    @Test
    fun aProtectedPageIsRefusedWithAClearMessage() {
        val r = ArticleExtractor.refusalForStatus(403)!!
        assertTrue(r.messageAr.contains("تسجيل الدخول"))
    }
}
