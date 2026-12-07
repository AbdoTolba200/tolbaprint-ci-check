package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/**
 * Row 52.23: THE SSRF GUARD of the article reader. fetchHtml fetches whatever link the user pastes,
 * so what stops a pasted or redirected link from reaching this device or the cloud metadata
 * address is the code these tests pin. If one fails, do not edit the test to pass: a guard changed.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green), which was its first answer.
 */
class ArticleSsrfGuardTest {

    // ---- the address rules, by literal (no DNS is needed for an IP literal) ----

    @Test
    fun `ssrf guard - loopback, link-local, any-local and multicast literals are refused by resolution`() {
        for (h in listOf("127.0.0.1", "169.254.169.254", "0.0.0.0", "224.0.0.1")) {
            assertEquals(
                "$h must be refused after resolution",
                "URL_HOST_NOT_ALLOWED",
                UrlPrintFetcher.resolvedHostRejectReason(h)
            )
            assertTrue("$h must be refused by the text rule", UrlPrintFetcher.articleHostBlocked(h))
        }
    }

    @Test
    fun `ssrf guard - an ordinary public address is allowed by both rules`() {
        assertNull(UrlPrintFetcher.resolvedHostRejectReason("8.8.8.8"))
        assertFalse(UrlPrintFetcher.articleHostBlocked("8.8.8.8"))
    }

    @Test
    fun `KNOWN GAP - resolution allows private LAN ranges, so a public NAME that resolves into 10-8 or 192-168 gets through`() {
        // Recorded, not endorsed. resolvedHostRejectReason allows private ranges ON PURPOSE for the
        // print path (documents on a home server or NAS; see its own KDoc). The article reader
        // inherits that call, and nobody has decided it for articles. A literal private address is
        // still refused by articleHostBlocked, so only a NAME that resolves privately slips past.
        // Decide it, then flip these two asserts. Until then this test names the gap.
        assertNull(UrlPrintFetcher.resolvedHostRejectReason("10.0.0.1"))
        assertNull(UrlPrintFetcher.resolvedHostRejectReason("192.168.1.5"))
        assertTrue(UrlPrintFetcher.articleHostBlocked("10.0.0.1"))
    }

    // ---- the hop path: fetchHtml itself, with a fake connection instead of a socket ----

    private class FakeConn(url: URL, private val code: Int, private val headers: Map<String, String>) :
        HttpURLConnection(url) {
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun connect() {}
        override fun getResponseCode(): Int = code
        override fun getHeaderField(name: String?): String? = headers[name]
        override fun getContentType(): String? = headers["Content-Type"]
    }

    private class Recorder(private val script: (String) -> FakeConn) {
        val opened = mutableListOf<String>()
        val conns = mutableListOf<FakeConn>()
        fun open(url: String): HttpURLConnection {
            opened += url
            return script(url).also { conns += it }
        }
    }

    private fun redirectTo(target: String): (String) -> FakeConn =
        { u -> FakeConn(URL(u), 302, mapOf("Location" to target)) }

    private val publicOk: (String) -> String? = { null }

    @Test
    fun `ssrf guard - a redirect to a private host is refused and that host is never opened`() {
        val r = Recorder(redirectTo("https://10.0.0.1/x"))
        val res = UrlPrintFetcher.fetchHtml(
            "https://news.example.com/a",
            openConnection = r::open,
            resolveReject = publicOk
        )
        assertFalse(res.ok)
        assertEquals(UrlPrintFetcher.ARTICLE_HOST_NOT_ALLOWED, res.reason)
        // The hop loop saw the redirect and refused it: only the first link was ever opened.
        assertEquals(listOf("https://news.example.com/a"), r.opened)
        // And the HTTP client was told not to follow it on its own.
        assertFalse(r.conns.single().instanceFollowRedirects)
    }

    @Test
    fun `ssrf guard - a redirect down to plain http is refused and never opened`() {
        val r = Recorder(redirectTo("http://news.example.com/a"))
        val res = UrlPrintFetcher.fetchHtml(
            "https://news.example.com/a",
            openConnection = r::open,
            resolveReject = publicOk
        )
        assertEquals(UrlPrintFetcher.ARTICLE_NOT_HTTPS, res.reason)
        assertEquals(1, r.opened.size)
    }

    @Test
    fun `ssrf guard - a redirect to a public name that resolves to this device is refused on the second hop`() {
        val r = Recorder(redirectTo("https://sneaky.example.net/x"))
        val resolver: (String) -> String? = { h ->
            if (h == "sneaky.example.net") "URL_HOST_NOT_ALLOWED" else null
        }
        val res = UrlPrintFetcher.fetchHtml(
            "https://news.example.com/a",
            openConnection = r::open,
            resolveReject = resolver
        )
        assertEquals(UrlPrintFetcher.ARTICLE_HOST_NOT_ALLOWED, res.reason)
        assertEquals(listOf("https://news.example.com/a"), r.opened)
    }

    @Test
    fun `a redirect loop stops at the hop limit`() {
        val r = Recorder(redirectTo("https://news.example.com/again"))
        val res = UrlPrintFetcher.fetchHtml(
            "https://news.example.com/a",
            openConnection = r::open,
            resolveReject = publicOk
        )
        assertEquals(UrlPrintFetcher.ARTICLE_TOO_MANY_REDIRECTS, res.reason)
        // ARTICLE_MAX_REDIRECTS is 5: the first link plus five hops, then it gives up.
        assertEquals(6, r.opened.size)
    }
}
