package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.SocketTimeoutException

class UrlPrintFetcherCodesTest {

    @Test
    fun `a cancelled fetch returns the code the UI matches on`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "upf-cancel-test")
        val result = UrlPrintFetcher.fetch(
            rawUrl = "https://example.com/report.pdf",
            outputDir = dir,
            isCancelled = { true }
        )
        assertFalse(result.ok)
        assertEquals(FlutterUiBridgeContract.ErrorCodes.FETCH_CANCELLED, result.reason)
        // Cancelled before any request: nothing was written.
        assertEquals("", result.outputPath)
    }

    @Test
    fun `a timeout and a generic transport failure are told apart`() {
        assertEquals(
            FlutterUiBridgeContract.ErrorCodes.FETCH_TIMEOUT,
            UrlPrintFetcher.failureReason(SocketTimeoutException("read timed out"))
        )
        assertEquals(
            FlutterUiBridgeContract.ErrorCodes.FETCH_NETWORK_ERROR,
            UrlPrintFetcher.failureReason(java.io.IOException("connection reset"))
        )
        assertEquals(
            FlutterUiBridgeContract.ErrorCodes.FETCH_NETWORK_ERROR,
            UrlPrintFetcher.failureReason(IllegalStateException("unexpected"))
        )
    }

    @Test
    fun `the code strings are the contract's, not copies`() {
        assertEquals("CANCELLED", FlutterUiBridgeContract.ErrorCodes.FETCH_CANCELLED)
        assertEquals("TIMEOUT", FlutterUiBridgeContract.ErrorCodes.FETCH_TIMEOUT)
        assertEquals("NETWORK_ERROR", FlutterUiBridgeContract.ErrorCodes.FETCH_NETWORK_ERROR)
        assertEquals("FILE_TOO_LARGE", FlutterUiBridgeContract.ErrorCodes.FETCH_FILE_TOO_LARGE)
    }

    @Test
    fun `a loopback host is still refused before any request`() {
        assertEquals("URL_HOST_NOT_ALLOWED", UrlPrintFetcher.rejectReason("http://127.0.0.1/doc.pdf"))
        assertEquals("URL_HOST_NOT_ALLOWED", UrlPrintFetcher.rejectReason("http://localhost/doc.pdf"))
        assertNull(UrlPrintFetcher.rejectReason("https://example.com/doc.pdf"))
    }
}
