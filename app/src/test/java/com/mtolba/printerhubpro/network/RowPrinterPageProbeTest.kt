package com.mtolba.printerhubpro.network

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL

/**
 * The probe against a real HTTP server on loopback: the bytes are served, fetched and judged, so the test
 * cannot agree with the code by construction.
 *
 * Four answers, which are the four things a page can do: be a printer, answer with nothing, be somebody
 * else's login, or never answer at all.
 *
 * Why one case below was rewritten (row 51.43's probe work, 11 December): the "nothing answers" case used
 * to bind a local port, close it and probe the dead port. That port is a number in a shared machine, so a
 * concurrent test that took it turned the case into an answer - Printer(evidence=cartridge) - and reddened
 * the chain. It cost three runs today, one of them with eight rows queued behind it. It now probes
 * 192.0.2.1, which is TEST-NET-1 (RFC 5737): reserved for documentation, so no test and no machine can bind
 * it, and the case cannot be taken over by anything. The Rust side uses the same address for the same
 * assertion, so the two suites say it the same way.
 *
 * The transport here is the test's own, and it lives in this file on purpose. Main has no unguarded
 * transport: the app's one is PrinterNetworkTools.pageProbeTransport(), which sends the GET through
 * ProbeRunner and DiscoveryProbeGuard. A plain GET in main would be a second, unguarded way to send bytes
 * to a device that has not identified itself, which is the thing row 51.18 exists to prevent.
 */
class RowPrinterPageProbeTest {

    private lateinit var server: TestPageServer
    private var port = 0

    private fun page(path: String, status: Int, body: String) {
        server.createContext(path) { exchange ->
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    @Before
    fun start() {
        server = TestPageServer.create(InetSocketAddress("127.0.0.1", 0))
        page("/printer", 200, """
            <html><head><title>HP LaserJet Pro M404dn</title></head>
            <body><h1>Device Status</h1>
            <table><tr><td>Black Cartridge</td><td>62%</td></tr>
            <tr><td>Total page count</td><td>14,201</td></tr></table></body></html>
        """.trimIndent())
        page("/empty", 200, "")
        page("/router", 200, """
            <html><head><title>Sign in</title></head>
            <body><form><input name="username"><input name="password" type="password">
            <p>DSL gateway firmware 4.2</p></form></body></html>
        """.trimIndent())
        page("/private", 401, "denied")
        server.createContext("/slow") { exchange ->
            Thread.sleep(1200)
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.close()
        }
        server.executor = null
        server.start()
        port = server.address.port
    }

    @After
    fun stop() = server.stop(0)

    private fun url(path: String) = "http://127.0.0.1:$port$path"

    private fun probe() = PrinterPageProbe(LoopbackTransport())

    /**
     * Probe [path] and require that the server actually served the request. A server that opens and serves
     * nothing, with a transport that also sent nothing, would otherwise let a test pass for the wrong reason.
     */
    private fun probeAndRequireServed(path: String, timeoutMs: Int? = null): PageVerdict {
        val before = server.servedRequests
        val verdict = if (timeoutMs == null) probe().probe(url(path)) else probe().probe(url(path), timeoutMs = timeoutMs)
        assertTrue(
            "the page server served no request, so this test passed without the transport reaching it",
            server.servedRequests > before
        )
        return verdict
    }

    @Test
    fun aPrinterPageIsAPrinterAndNamesTheWordThatDecidedIt() {
        val verdict = probeAndRequireServed("/printer")
        assertTrue("expected a printer, got $verdict", verdict is PageVerdict.Printer)
        assertEquals("cartridge", (verdict as PageVerdict.Printer).evidence)
    }

    @Test
    fun aPageThatAnswersWithNothingIsNotEvidenceOfAnything() {
        assertEquals(PageVerdict.Nothing, probeAndRequireServed("/empty"))
    }

    @Test
    fun someoneElsesLoginIsNotAPrinter() {
        val verdict = probeAndRequireServed("/router")
        assertTrue("expected not-a-printer, got $verdict", verdict is PageVerdict.NotAPrinter)
    }

    @Test
    fun aPageThatWantsCredentialsIsNotAPrinter() {
        val verdict = probeAndRequireServed("/private")
        assertEquals(PageVerdict.NotAPrinter("HTTP 401: it wants credentials"), verdict)
    }

    @Test
    fun aServerThatNeverAnswersIsNoAnswerNotASilentNo() {
        val verdict = probeAndRequireServed("/slow", timeoutMs = 300)
        assertTrue("expected no answer, got $verdict", verdict is PageVerdict.NoAnswer)
        assertTrue((verdict as PageVerdict.NoAnswer).reason.contains("timed out"))
    }

    @Test
    fun anAddressNothingListensOnIsNoAnswer() {
        // 192.0.2.1 is TEST-NET-1 (RFC 5737): an address reserved for documentation, which nothing can bind.
        // The closed local port this used to probe was a number on a shared machine, and a concurrent test
        // that took it made this case answer as a printer. This one cannot be taken over by anything.
        val verdict = probe().probe("http://192.0.2.1:631/printer", timeoutMs = 500)
        assertTrue("expected no answer, got $verdict", verdict is PageVerdict.NoAnswer)
    }

    @Test
    fun aClaimedPeerAsksItsOwnPageAndAPrinterAnswerComesBack() {
        // The claim is what WifiDirectPeerIdentity.claimFor builds from a formed group: a model name and the
        // address the group gave. This is the probe actually being asked about a peer, not judged by hand.
        val claim = WifiDirectPeerIdentity.Claim("HP LaserJet Pro M404dn", "hp", url("/printer"))
        val before = server.servedRequests
        val verdict = probeClaim(claim, probe())
        assertTrue(
            "the page server served no request, so this test passed without the transport reaching it",
            server.servedRequests > before
        )
        assertTrue("expected a printer, got $verdict", verdict is PageVerdict.Printer)
    }

    @Test
    fun aPeerWithNoClaimIsNeverAskedAndHasNoVerdict() {
        // No address, no page, no verdict. Null here is what keeps the row saying "(page not checked)".
        assertNull(probeClaim(null, probe()))
    }

    /** A plain GET to this test's own loopback server. Test-only: see the class header. */
    private class LoopbackTransport : PageTransport {
        override fun get(url: String, timeoutMs: Int): PageAnswer {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
            }
            return try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                PageAnswer(status, stream?.bufferedReader()?.use { it.readText() }, null)
            } catch (e: java.net.SocketTimeoutException) {
                PageAnswer(null, null, "timed out after ${timeoutMs}ms")
            } catch (e: Exception) {
                PageAnswer(null, null, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
            } finally {
                connection.disconnect()
            }
        }
    }
}
