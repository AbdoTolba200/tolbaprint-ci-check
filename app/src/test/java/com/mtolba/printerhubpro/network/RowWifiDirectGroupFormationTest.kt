package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL

/**
 * The group seam, driven by a fake manager.
 *
 * A P2P group cannot be formed on an emulator, so the three platform calls are behind
 * [WifiDirectGroupManager] and the fake below produces what a real one would: a group that formed with an
 * owner address, or one that did not. What is proved here is the decision those calls feed, and the chain
 * from it to the row - which is everything except the platform answering.
 */
class RowWifiDirectGroupFormationTest {

    private class FakeManager(
        private val connected: Boolean,
        private val info: WifiDirectGroupFormation.GroupInfo?
    ) : WifiDirectGroupManager {
        var connectCalls = 0
        var infoCalls = 0
        override fun connect(deviceAddress: String, onResult: (Boolean) -> Unit) {
            connectCalls++
            onResult(connected)
        }
        override fun requestGroupInfo(onInfo: (WifiDirectGroupFormation.GroupInfo?) -> Unit) {
            infoCalls++
            onInfo(info)
        }
    }

    private val printerPeer = WifiDirectGroupFormation.Peer("DIRECT-3f-HP LaserJet Pro M404dn", "aa:bb:cc:dd:ee:ff")

    private fun session(manager: WifiDirectGroupManager): WifiDirectPeerSession =
        WifiDirectPeerSession(manager, PrinterPageProbe(LoopbackTransport()))

    @Test
    fun aGroupThatFormedGivesAClaimAtTheGroupOwnersAddress() {
        val manager = FakeManager(true, WifiDirectGroupFormation.GroupInfo(true, "192.168.49.1", false))
        var claim: WifiDirectPeerIdentity.Claim? = null
        var verdict: PageVerdict? = null
        session(manager).open(printerPeer) { c, v -> claim = c; verdict = v }

        assertEquals("http://192.168.49.1/", claim?.webAddress)
        assertEquals("hp", claim?.make)
        assertEquals(1, manager.connectCalls)
        assertEquals(1, manager.infoCalls)
        // A claim is permission to ask, so the probe was asked - at 192.168.49.1, which nothing answers here.
        // That it comes back NoAnswer rather than null is the proof the address reached the transport.
        assertTrue("the claim was not asked: $verdict", verdict is PageVerdict.NoAnswer)
    }

    @Test
    fun noGroupIsNoClaimAndNoVerdict() {
        var called = false
        session(FakeManager(true, WifiDirectGroupFormation.GroupInfo(false, null, false)))
            .open(printerPeer) { c, v -> called = true; assertNull(c); assertNull(v) }
        assertTrue(called)
    }

    @Test
    fun aGroupThatDidNotFormIsNoClaimEvenWhenAnAddressIsStillReported() {
        // The stale case, and the one that separates "no group" from "no address": a group that has dissolved
        // can still report the owner address it had. Without the formed flag that address becomes a claim and
        // the app probes a peer that is gone. The earlier no-group test passed on a null address and would
        // have stayed green with the formed check deleted - which is how this case was found.
        val manager = FakeManager(true, WifiDirectGroupFormation.GroupInfo(false, "192.168.49.1", false))
        var claim: WifiDirectPeerIdentity.Claim? = null
        session(manager).open(printerPeer) { c, _ -> claim = c }
        assertNull(claim)
    }

    @Test
    fun aConnectionThatFailedAsksNothingAndClaimsNothing() {
        val manager = FakeManager(false, WifiDirectGroupFormation.GroupInfo(true, "192.168.49.1", false))
        var claim: WifiDirectPeerIdentity.Claim? = null
        session(manager).open(printerPeer) { c, _ -> claim = c }
        assertNull(claim)
        assertEquals("a failed connect must not go on to ask for the group", 0, manager.infoCalls)
    }

    @Test
    fun aPeerWithNoAddressIsNeverConnected() {
        val manager = FakeManager(true, WifiDirectGroupFormation.GroupInfo(true, "192.168.49.1", false))
        var claim: WifiDirectPeerIdentity.Claim? = null
        session(manager).open(WifiDirectGroupFormation.Peer("HP LaserJet", null)) { c, _ -> claim = c }
        assertNull(claim)
        assertEquals(0, manager.connectCalls)
    }

    @Test
    fun aGroupOwnerWhosePageAnswersAsAPrinterIsTheOnlyWayWebSupportTurnsOn() {
        // The real chain: a group formed, a claim from the group owner's address, the page asked, the row built.
        var server: TestPageServer? = null
        try {
            server = TestPageServer.create(InetSocketAddress("127.0.0.1", 0))
            server.createContext("/") { exchange ->
                val bytes = "<html><title>HP LaserJet</title><body>Black Cartridge 62%</body></html>".toByteArray()
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.executor = null
            server.start()
            val claim = WifiDirectPeerIdentity.Claim(
                "HP LaserJet Pro M404dn", "hp", "http://127.0.0.1:${server.address.port}/"
            )
            val verdict = probeClaim(claim, PrinterPageProbe(LoopbackTransport()))
            assertTrue(
                "the page server served no request, so this test passed without the probe reaching it",
                server.servedRequests > 0
            )
            assertTrue(verdict is PageVerdict.Printer)
            assertTrue("a printer page turns web support on", WifiDirectPeerIdentity.pageOutcome(verdict).webSupported)

            // And every other answer leaves it off. Same chain, only the page differs.
            listOf(
                PageVerdict.Nothing,
                PageVerdict.NotAPrinter("HTTP 401: it wants credentials"),
                PageVerdict.NoAnswer("timed out after 300ms"),
                null
            ).forEach { other ->
                assertFalse("$other turned web support on", WifiDirectPeerIdentity.pageOutcome(other).webSupported)
            }
        } finally {
            server?.stop(0)
        }
    }

    /** A plain GET to this test's own loopback server. Test-only: main has no unguarded transport. */
    private class LoopbackTransport : PageTransport {
        override fun get(url: String, timeoutMs: Int): PageAnswer {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
            }
            return try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                PageAnswer(status, stream?.bufferedReader()?.use { it.readText() }, null)
            } catch (e: java.net.SocketTimeoutException) {
                PageAnswer(null, null, "timed out after ${timeoutMs}ms")
            } catch (e: Exception) {
                PageAnswer(null, null, e.javaClass.simpleName)
            } finally {
                connection.disconnect()
            }
        }
    }
}
