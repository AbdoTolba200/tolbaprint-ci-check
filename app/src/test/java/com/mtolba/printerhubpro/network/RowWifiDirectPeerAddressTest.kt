package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three states a Wi-Fi Direct row can be in, and the address each one may or may not carry.
 *
 * Each test here exists to fail if its state collapses into another: a forming peer that borrows the MAC as an
 * address, a failure that speaks for a printer the app never asked, a formed group that turns web support on
 * because it formed rather than because a page answered.
 */
class RowWifiDirectPeerAddressTest {

    private val mac = "02:11:22:33:44:55"

    private class FakeManager(
        private val connected: Boolean,
        private val group: WifiDirectGroupFormation.GroupInfo?
    ) : WifiDirectGroupManager {
        val connectCalls = mutableListOf<String>()

        override fun connect(deviceAddress: String, onResult: (Boolean) -> Unit) {
            connectCalls += deviceAddress
            onResult(connected)
        }

        override fun requestGroupInfo(onInfo: (WifiDirectGroupFormation.GroupInfo?) -> Unit) {
            onInfo(group)
        }
    }

    private fun transport(status: Int, body: String) = PageTransport { _, _ -> PageAnswer(status, body, null) }

    private fun row(connectionAddress: String = mac) = PrinterDevice(
        id = "row-1",
        name = "HP LaserJet M404",
        ip = "0.0.0.0",
        connectionType = "Wi-Fi Direct",
        connectionAddress = connectionAddress,
        deviceKind = "Wi-Fi Direct peer"
    )

    private fun states(manager: WifiDirectGroupManager, body: String, row: PrinterDevice = row()):
        List<WifiDirectPeerAddress.State> {
        val session = WifiDirectPeerSession(manager, PrinterPageProbe(transport(200, body)))
        val seen = mutableListOf<WifiDirectPeerAddress.State>()
        WifiDirectPeerAddress.resolve(row, session) { seen += it }
        return seen
    }

    private fun formingState() = WifiDirectPeerAddress.State.Forming("HP LaserJet M404")

    /**
     * A peer that is still forming has no address, and the one address it does hold - its MAC - is what the
     * platform is called with, never what the row shows. The MAC may appear as the manager's argument and
     * nowhere else.
     */
    @Test
    fun aPeerWhoseGroupIsStillFormingOffersNoAddressAndIsNeverGivenItsMac() {
        val manager = FakeManager(connected = false, group = null)
        val first = states(manager, "toner").first()

        assertTrue("the first state is the forming one", first is WifiDirectPeerAddress.State.Forming)
        assertNull("a forming peer has no address", first.address)
        assertNull("a forming peer was not asked, so it has no verdict", first.verdict)
        assertFalse("a forming peer is not web supported", first.webSupported)
        assertFalse("the forming words do not carry the MAC", first.details.contains(mac))
        assertFalse("the forming words do not offer an address", Regex("""\d{1,3}(\.\d{1,3}){3}""").containsMatchIn(first.details))

        val applied = WifiDirectPeerAddress.apply(row(), first)
        assertEquals("the row keeps its own address", "0.0.0.0", applied.ip)
        assertEquals("no place to ask at", "", applied.webUrl)
        assertEquals("a forming peer is a Notice", "Notice", applied.category)
        assertEquals("the row keeps its identity", "row-1", applied.id)

        assertEquals("the MAC is what the platform was called with", listOf(mac), manager.connectCalls)
    }

    /**
     * A group that never formed is a refusal with a reason, and the app asked no printer anything - so no word
     * in it may speak for a printer. This is the state that used to reach the user as "the printer reported no
     * known protocol" from a path that never asked.
     */
    @Test
    fun aPeerWhoseGroupNeverFormedSaysSoAndNeverSpeaksForThePrinter() {
        val manager = FakeManager(connected = false, group = null)
        val last = states(manager, "toner").last()

        assertTrue("a failed connect is a failure", last is WifiDirectPeerAddress.State.Failed)
        assertEquals(
            "the reason is the group, not the peer",
            WifiDirectPeerAddress.Refusal.GROUP_GAVE_NO_ADDRESS,
            (last as WifiDirectPeerAddress.State.Failed).reason
        )
        assertNull("a failure carries no address", last.address)
        assertNull("a failure carries no verdict", last.verdict)
        assertFalse("a failure is not web supported", last.webSupported)
        assertFalse("nothing says a printer reported anything", last.details.lowercase().contains("report"))
        assertFalse("nothing names a protocol the app never asked about", last.details.lowercase().contains("protocol"))

        val applied = WifiDirectPeerAddress.apply(row(), last)
        assertEquals("the row keeps its own address", "0.0.0.0", applied.ip)
        assertEquals("no place to ask at", "", applied.webUrl)
        assertEquals("a refusal is a Notice", "Notice", applied.category)
        assertFalse(applied.webSupported)
    }

    /** A row with no address to connect to is refused before the platform is asked at all. */
    @Test
    fun aPeerWithNoAddressToConnectToIsRefusedWithoutAskingThePlatform() {
        val manager = FakeManager(connected = true, group = null)
        val last = states(manager, "toner", row(connectionAddress = "")).last()

        assertEquals(
            WifiDirectPeerAddress.Refusal.PEER_GAVE_NO_ADDRESS,
            (last as WifiDirectPeerAddress.State.Failed).reason
        )
        assertTrue("the platform was never asked", manager.connectCalls.isEmpty())
    }

    /** A formed group gives the address a page is asked at, and a printer's answer is what turns web support on. */
    @Test
    fun aFormedGroupCarriesTheGroupOwnersAddressAndAPrinterAnswerTurnsWebSupportOn() {
        val manager = FakeManager(
            connected = true,
            group = WifiDirectGroupFormation.GroupInfo(true, "192.168.49.1", false)
        )
        val last = states(manager, "<h1>toner level 40%</h1>").last()

        assertTrue("a formed group with a model name is a claim", last is WifiDirectPeerAddress.State.Formed)
        last as WifiDirectPeerAddress.State.Formed
        assertEquals("the address is the group owner's", "http://192.168.49.1/", last.address)
        assertTrue("a page that named printing turns web support on", last.webSupported)
        assertEquals("the claim keeps the name it was given", "HP LaserJet M404", last.claim.name)

        val applied = WifiDirectPeerAddress.apply(row(), last)
        assertEquals("the row carries the address the page was asked at", "192.168.49.1", applied.ip)
        assertEquals("http://192.168.49.1/", applied.webUrl)
        assertTrue(applied.webSupported)
        assertEquals("Discovered", applied.category)
    }

    /**
     * The collapse this state exists to prevent: a group forming is not a printer answering. A formed group
     * whose page was someone else's login screen stays formed and stays not web supported.
     */
    @Test
    fun aFormedGroupWhosePageSaidNothingIsStillFormedAndStillNotWebSupported() {
        val manager = FakeManager(
            connected = true,
            group = WifiDirectGroupFormation.GroupInfo(true, "192.168.49.1", false)
        )
        val last = states(manager, "<form>username password</form>").last()

        assertTrue("the group formed, so the state is formed", last is WifiDirectPeerAddress.State.Formed)
        last as WifiDirectPeerAddress.State.Formed
        assertFalse("a page that is not a printer does not turn web support on", last.webSupported)
        assertTrue("the words say what answered", last.deviceKind.contains("not a printer"))
        assertEquals("http://192.168.49.1/", last.address)
    }
}
