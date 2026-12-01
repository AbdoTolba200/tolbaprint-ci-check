package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlPrintFetcherTest {
    @Test fun `only http and https without credentials are accepted`() {
        assertNull(UrlPrintFetcher.rejectReason("https://example.com/a.pdf"))
        assertNull(UrlPrintFetcher.rejectReason("http://192.168.1.20/doc.pdf"))
        assertEquals("URL_SCHEME_NOT_ALLOWED", UrlPrintFetcher.rejectReason("file:///sdcard/a.pdf"))
        assertEquals("URL_SCHEME_NOT_ALLOWED", UrlPrintFetcher.rejectReason("ftp://x.com/a.pdf"))
        assertEquals("URL_SCHEME_NOT_ALLOWED", UrlPrintFetcher.rejectReason("javascript:alert(1)"))
        assertEquals("URL_HAS_CREDENTIALS", UrlPrintFetcher.rejectReason("https://user:pw@example.com/a.pdf"))
        assertEquals("URL_INVALID", UrlPrintFetcher.rejectReason(""))
        assertEquals("URL_INVALID", UrlPrintFetcher.rejectReason("https://"))
    }

    @Test fun `loopback and metadata hosts are refused`() {
        assertEquals("URL_HOST_NOT_ALLOWED", UrlPrintFetcher.rejectReason("http://localhost/a.pdf"))
        assertEquals("URL_HOST_NOT_ALLOWED", UrlPrintFetcher.rejectReason("http://127.0.0.1:8080/a.pdf"))
        assertEquals("URL_HOST_NOT_ALLOWED", UrlPrintFetcher.rejectReason("http://169.254.169.254/latest"))
    }

    @Test fun `file kind comes from magic bytes not the server`() {
        assertEquals("pdf", UrlPrintFetcher.sniffExtension("%PDF-1.7".toByteArray()))
        assertEquals("jpg", UrlPrintFetcher.sniffExtension(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("png", UrlPrintFetcher.sniffExtension(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertNull(UrlPrintFetcher.sniffExtension("<html>".toByteArray()))
        assertNull(UrlPrintFetcher.sniffExtension(ByteArray(0)))
    }
}
