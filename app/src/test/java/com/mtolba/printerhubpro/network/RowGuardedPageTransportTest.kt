package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface

/**
 * The app's one page transport, end to end: PrinterNetworkTools.pageProbeTransport() builds the request the
 * guard decides on, fetchWebIdentity fetches it, and the judge reads what came back.
 *
 * This is the seam the loopback test cannot reach. RowPrinterPageProbeTest proves the decision against a
 * server it owns; this proves the transport the app actually uses is the one that reaches the server, that the
 * status the judge reads is the status the server sent, and that CleartextPolicy is still in front of it.
 *
 * The server is bound to a private LAN address, not to loopback, because CleartextPolicy refuses 127/8 on
 * purpose (PrivateNetworkGuard: "loopback is NOT a printer"). On a host with no private address the two
 * fetching tests skip rather than pass, and say so.
 */
class RowGuardedPageTransportTest {

    private fun privateLanAddress(): String? =
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .firstOrNull { !it.startsWith("127.") && PrivateNetworkGuard.isPrivateLanHost(it) }

    private fun withLanPageServer(block: (base: String) -> Unit) {
        val lan = privateLanAddress()
        assumeTrue("no private LAN address on this host to bind a page server to", lan != null)
        val server = TestPageServer.create(InetSocketAddress(lan, 0))
        fun page(path: String, status: Int, body: String) = server.createContext(path) { exchange ->
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        page("/printer", 200, "<html><head><title>HP LaserJet Pro M404dn</title></head><body>Black Cartridge 62%</body></html>")
        page("/private", 401, "denied")
        server.executor = null
        server.start()
        try {
            block("http://$lan:${server.address.port}")
            assertTrue(
                "the page server served no request, so this test passed without the transport reaching it",
                server.servedRequests > 0
            )
        } finally {
            server.stop(0)
        }
    }

    private fun probe() = PrinterPageProbe(PrinterNetworkTools.pageProbeTransport())

    @Test
    fun theTransportTheAppUsesFetchesThePageAndTheJudgeCallsItAPrinter() = withLanPageServer { base ->
        val verdict = probe().probe("$base/printer")
        assertTrue("the guarded transport did not reach the page: $verdict", verdict is PageVerdict.Printer)
        assertEquals("cartridge", (verdict as PageVerdict.Printer).evidence)
    }

    @Test
    fun theStatusTheServerSentIsTheStatusTheJudgeReads() = withLanPageServer { base ->
        // fetchWebIdentity returns early on a non-2xx carrying only the Server header. If the status stops
        // being carried out of it, a login screen arrives as Nothing and reads as an empty page.
        assertEquals(
            PageVerdict.NotAPrinter("HTTP 401: it wants credentials"),
            probe().probe("$base/private")
        )
    }

    @Test
    fun aPlainHttpAddressOffTheLanIsRefusedBeforeAnySocketOpens() {
        // CleartextPolicy: plain http only to a private LAN host, decided by string parsing - no DNS lookup,
        // no socket. The judge sees no answer, not a printer.
        val verdict = probe().probe("http://example.com/printer")
        assertTrue("expected no answer, got $verdict", verdict is PageVerdict.NoAnswer)
    }
}
