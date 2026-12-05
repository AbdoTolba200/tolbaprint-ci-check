package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.23: the article fetch moved below the Dart layer (row2.7), so these rules are Kotlin's
 * now. This file tests the pure rule surface. The socket loop in fetchHtml itself needs a device
 * or a live server and is not exercised here (stated, not hidden).
 */
class ArticleFetchRulesTest {

    @Test
    fun `https only`() {
        assertEquals(UrlPrintFetcher.ARTICLE_NOT_HTTPS, UrlPrintFetcher.articleRejectReason("http://example.com/a"))
        assertEquals(UrlPrintFetcher.ARTICLE_INVALID_LINK, UrlPrintFetcher.articleRejectReason("ftp://example.com/a"))
        assertEquals(UrlPrintFetcher.ARTICLE_INVALID_LINK, UrlPrintFetcher.articleRejectReason("file:///etc/passwd"))
        assertEquals(UrlPrintFetcher.ARTICLE_INVALID_LINK, UrlPrintFetcher.articleRejectReason("javascript:alert(1)"))
        assertNull(UrlPrintFetcher.articleRejectReason("https://example.com/a"))
    }

    @Test
    fun `a link that is not a link is invalid, not a host problem`() {
        assertEquals(UrlPrintFetcher.ARTICLE_INVALID_LINK, UrlPrintFetcher.articleRejectReason(""))
        assertEquals(UrlPrintFetcher.ARTICLE_INVALID_LINK, UrlPrintFetcher.articleRejectReason("   "))
        assertEquals(UrlPrintFetcher.ARTICLE_INVALID_LINK, UrlPrintFetcher.articleRejectReason("not a url"))
        assertEquals(UrlPrintFetcher.ARTICLE_INVALID_LINK, UrlPrintFetcher.articleRejectReason("https:///a"))
        // A link that carries credentials is refused before any request.
        assertEquals(UrlPrintFetcher.ARTICLE_INVALID_LINK, UrlPrintFetcher.articleRejectReason("https://u:p@example.com/a"))
    }

    @Test
    fun `this device, private ranges and intranet names are refused`() {
        val blocked = listOf(
            "localhost", "127.0.0.1", "10.1.2.3", "192.168.1.5", "172.16.0.1",
            "172.31.255.255", "169.254.1.1", "0.0.0.0", "::1", "fd00::1",
            "fe80::1", "printer.local", "router", "100.64.0.1"
        )
        for (h in blocked) {
            assertTrue("$h should be blocked", UrlPrintFetcher.articleHostBlocked(h))
        }
        // The same hosts refused through a link. IPv6 literals are covered above because a
        // bracketless literal is not a URL this parser accepts at all.
        for (h in listOf("localhost", "127.0.0.1", "10.1.2.3", "192.168.1.5", "169.254.1.1", "printer.local", "router", "100.64.0.1")) {
            assertEquals(
                "$h should be refused as a host",
                UrlPrintFetcher.ARTICLE_HOST_NOT_ALLOWED,
                UrlPrintFetcher.articleRejectReason("https://$h/a")
            )
        }
        // A bracketed literal is how an IPv6 host actually arrives from java.net.URI, which keeps
        // the brackets; both spellings are refused.
        assertEquals(
            UrlPrintFetcher.ARTICLE_HOST_NOT_ALLOWED,
            UrlPrintFetcher.articleRejectReason("https://[::1]/a")
        )
        assertTrue(UrlPrintFetcher.articleHostBlocked("[::1]"))
    }

    @Test
    fun `ordinary public hosts pass`() {
        for (h in listOf("example.com", "news.example.co.uk", "8.8.8.8", "172.32.0.1")) {
            assertFalse("$h should be allowed", UrlPrintFetcher.articleHostBlocked(h))
            assertNull(UrlPrintFetcher.articleRejectReason("https://$h/a"))
        }
    }

    @Test
    fun `the same rule refuses a redirect target`() {
        // fetchHtml re-checks every hop with articleRejectReason, so a hop that leaves https or
        // reaches a private host is refused exactly as a first link would be.
        assertEquals(UrlPrintFetcher.ARTICLE_HOST_NOT_ALLOWED, UrlPrintFetcher.articleRejectReason("https://10.0.0.1/x"))
        assertEquals(UrlPrintFetcher.ARTICLE_NOT_HTTPS, UrlPrintFetcher.articleRejectReason("http://example.com/a"))
    }

    @Test
    fun `a name that resolves to this device is refused by resolution`() {
        // fetchHtml calls this after the text check on every hop, the same call the print path makes.
        // The mechanism is what is tested here: a name whose resolution is this device is refused.
        assertEquals("URL_HOST_NOT_ALLOWED", UrlPrintFetcher.resolvedHostRejectReason("localhost"))
        // The wiring itself (a public name that resolves locally) needs a resolver and a device.
    }

    @Test
    fun `only html and xhtml are accepted`() {
        assertTrue(UrlPrintFetcher.isHtmlContentType("text/html; charset=utf-8"))
        assertTrue(UrlPrintFetcher.isHtmlContentType("application/xhtml+xml"))
        assertFalse(UrlPrintFetcher.isHtmlContentType("application/pdf"))
        assertFalse(UrlPrintFetcher.isHtmlContentType("application/json"))
        assertFalse(UrlPrintFetcher.isHtmlContentType(null))
        assertFalse(UrlPrintFetcher.isHtmlContentType(""))
    }

    @Test
    fun `every refusal has its own code`() {
        val codes = listOf(
            UrlPrintFetcher.ARTICLE_OK,
            UrlPrintFetcher.ARTICLE_INVALID_LINK,
            UrlPrintFetcher.ARTICLE_NOT_HTTPS,
            UrlPrintFetcher.ARTICLE_HOST_NOT_ALLOWED,
            UrlPrintFetcher.ARTICLE_ACCESS_REFUSED,
            UrlPrintFetcher.ARTICLE_NOT_HTML,
            UrlPrintFetcher.ARTICLE_TOO_LARGE,
            UrlPrintFetcher.ARTICLE_NETWORK,
            UrlPrintFetcher.ARTICLE_TOO_MANY_REDIRECTS
        )
        assertEquals("two problems share one code", codes.size, codes.toSet().size)
        // The Dart side maps these strings; a rename here must not quietly change them.
        assertEquals("ARTICLE_TOO_MANY_REDIRECTS", UrlPrintFetcher.ARTICLE_TOO_MANY_REDIRECTS)
        assertEquals("ARTICLE_HTTP_", UrlPrintFetcher.ARTICLE_HTTP_PREFIX)
    }
}
