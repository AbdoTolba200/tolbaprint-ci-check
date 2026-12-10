package com.mtolba.printerhubpro.network

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import com.mtolba.printerhubpro.nativecore.RustNetBridge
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
 * purpose (the engine's rule: "loopback is NOT a printer"). On a host with no private address the two
 * fetching tests skip rather than pass, and say so.
 *
 * The private-LAN answer is the engine's ([RustNetBridge.isPrivateLanHost]), and a JVM test cannot load the
 * native library, so this class supplies that answer through the existing test seam rather than keeping a
 * copy of the ranges: the parity corpus (tools/fixtures/private_lan_hosts.json) answers every host it has a
 * row for, and the address this test binds its own server to answers private. The assertions below are about
 * the transport, never about the predicate.
 */
class RowGuardedPageTransportTest {

    /** The address this class binds its page server to. */
    private val lanAddress: String? by lazy { pickPrivateLanAddress() }

    @Before
    fun thePrivateLanAnswerComesFromTheEngineSeam() {
        RustNetBridge.privateLanHostOverrideForTest = ::engineAnswer
    }

    @After
    fun clearThePrivateLanAnswer() {
        RustNetBridge.privateLanHostOverrideForTest = null
    }

    /**
     * The engine's answer, as the corpus gives it. The corpus holds fixed hosts and cannot hold the address
     * of the machine this test runs on, so that one address - the one the server is bound to - answers
     * private. Everything the corpus does not know is refused, which is the engine's answer for an unknown
     * public name too.
     */
    private fun engineAnswer(host: String): Boolean =
        if (PrivateLanHostCorpus.knows(host)) PrivateLanHostCorpus.answer(host) else host == lanAddress

    /**
     * Where to listen. This is not the guard's rule: `isSiteLocalAddress` is the JDK's own classification of
     * a local interface (10/8, 172.16/12, 192.168/16), used here only to pick a bindable address. Whether
     * the transport may talk to it is still the guard's decision, supplied above.
     */
    private fun pickPrivateLanAddress(): String? =
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress

    private fun withLanPageServer(block: (base: String) -> Unit) {
        val lan = lanAddress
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
