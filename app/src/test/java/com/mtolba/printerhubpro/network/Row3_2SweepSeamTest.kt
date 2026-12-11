package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Row 3.2, the part the page says needs a seam first: what the LAN sweep asks the engine, and what it
 * does with each answer.
 *
 * The sweep used to call the JNI bridge statically, so no JVM test could stand in for the engine and
 * nothing could say what the app asks for. SweepEngine is that seam; this file drives it with a fake.
 *
 * What this witnesses: the range a sweep covers is the engine's answer and not arithmetic done in
 * Kotlin - the fake records exactly the bounds it was handed, and the sweep's own coverage carries the
 * same prefix and bounds; and each of the four ways a sweep can fail to run keeps its own code, so
 * "there is no network to sweep", "the engine is missing", "the engine failed" and "the engine refused
 * the sweep" stay four different sentences on screen.
 *
 * What it does not witness: the positive path, where hosts answer and get probed. That half leaves the
 * engine and enters real sockets, so it stays where the row already puts it - the emulator rig.
 *
 * Written, not compiled and not run here: there is no Android SDK in this sandbox, so CI is its first
 * compile.
 */
@RunWith(RobolectricTestRunner::class)
class Row3_2SweepSeamTest {

    private lateinit var realEngine: SweepEngine

    @Before
    fun keepTheShippedEngine() {
        // The seam's default is the real bridge. Captured so every test leaves it as it found it: a
        // forgotten restore would make later tests sweep a fake range without saying so.
        realEngine = PrinterNetworkTools.sweepEngine
    }

    @After
    fun restoreTheShippedEngine() {
        PrinterNetworkTools.sweepEngine = realEngine
    }

    private class FakeEngine(
        private val choice: RustNetBridge.SubnetChoice,
        private val start: RustNetBridge.DiscoverySessionStart
    ) : SweepEngine {
        var askedPrefix: String? = null
        var askedStart: Int? = null
        var askedEnd: Int? = null
        var startedWith: List<Triple<String, Int, Int>> = emptyList()

        override fun chooseSubnet(
            overridePrefix: String,
            storedPrefix: String,
            startHost: Int,
            endHost: Int,
            interfacesJson: String
        ): RustNetBridge.SubnetChoice {
            askedPrefix = storedPrefix
            askedStart = startHost
            askedEnd = endHost
            return choice
        }

        override fun startDiscovery(
            subnet: String,
            startHost: Int,
            endHost: Int,
            timeoutMs: Int,
            profile: String,
            networkKind: String,
            networkConfirmed: Boolean,
            noticeAcknowledged: Boolean,
            localAddress: String
        ): RustNetBridge.DiscoverySessionStart {
            startedWith = startedWith + Triple(subnet, startHost, endHost)
            return start
        }
    }

    private fun range(prefix: String, from: Int, to: Int) = RustNetBridge.SubnetRange(
        prefix = prefix,
        startHost = from,
        endHost = to,
        source = "derived",
        sweepLeavesPartOfTheNetworkUnswept = false,
        interfaceName = "wlan0",
        interfaceAddress = "$prefix.20",
        interfacePrefixLength = 24,
        interfaceNetwork = "$prefix.0/24",
        transport = "wifi"
    )

    private fun settings() = AppSettings()

    @Test
    fun theSweepCoversTheRangeTheEngineChoseAndNotOneItComputedItself() {
        val chosen = range("192.168.1", 1, 254)
        val engine = FakeEngine(
            choice = RustNetBridge.SubnetChoice(range = chosen, ranges = listOf(chosen)),
            // The engine refuses this sweep, which is the one answer that returns before any socket
            // is opened, so the range can be read without the network.
            start = RustNetBridge.DiscoverySessionStart(
                ok = false,
                sessionId = "",
                hostsDiscovered = 0,
                hosts = emptyList(),
                refusalCode = "NETWORK_NEEDS_CONFIRMATION"
            )
        )
        PrinterNetworkTools.sweepEngine = engine

        val context = RuntimeEnvironment.getApplication()
        val sweep = runBlocking {
            PrinterNetworkTools.scanSubnet(
                context = context,
                settings = settings(),
                networkKind = "untrusted",
                networkConfirmed = false,
                noticeAcknowledged = false
            )
        }

        assertEquals("the sweep asked the engine for the range it covers", "192.168.1", engine.startedWith.single().first)
        assertEquals(1, engine.startedWith.single().second)
        assertEquals(254, engine.startedWith.single().third)
        assertTrue("a refused sweep is refused, not empty", sweep.refused)
        assertEquals("NETWORK_NEEDS_CONFIRMATION", sweep.refusalCode)
        assertEquals(0, sweep.devices.size)
        assertEquals("192.168.1", sweep.coverages.single().prefix)
        assertEquals(1, sweep.coverages.single().startHost)
        assertEquals(254, sweep.coverages.single().endHost)
    }

    @Test
    fun aSweepWithNoRangeKeepsItsOwnReason() {
        val engine = FakeEngine(
            choice = RustNetBridge.SubnetChoice(range = null, engineUnavailable = true),
            start = RustNetBridge.DiscoverySessionStart(
                ok = false, sessionId = "", hostsDiscovered = 0, hosts = emptyList()
            )
        )
        PrinterNetworkTools.sweepEngine = engine

        val sweep = runBlocking {
            PrinterNetworkTools.scanSubnet(
                context = RuntimeEnvironment.getApplication(),
                settings = settings(),
                networkKind = "private",
                networkConfirmed = true,
                noticeAcknowledged = true
            )
        }
        assertTrue(sweep.refused)
        assertEquals("ENGINE_UNAVAILABLE", sweep.refusalCode)
        assertTrue("nothing was swept, so the engine was never asked to start", engine.startedWith.isEmpty())
    }

    @Test
    fun anEngineFailureIsNotTheSameAnswerAsNoNetwork() {
        val failed = FakeEngine(
            choice = RustNetBridge.SubnetChoice(range = null, failure = "boom"),
            start = RustNetBridge.DiscoverySessionStart(
                ok = false, sessionId = "", hostsDiscovered = 0, hosts = emptyList()
            )
        )
        PrinterNetworkTools.sweepEngine = failed
        val failedSweep = runBlocking {
            PrinterNetworkTools.scanSubnet(
                context = RuntimeEnvironment.getApplication(),
                settings = settings(),
                networkKind = "private",
                networkConfirmed = true,
                noticeAcknowledged = true
            )
        }
        assertEquals("SUBNET_CHOICE_FAILED", failedSweep.refusalCode)

        val nothing = FakeEngine(
            choice = RustNetBridge.SubnetChoice(range = null, noRangeReason = "noActiveInterfaceNamed"),
            start = RustNetBridge.DiscoverySessionStart(
                ok = false, sessionId = "", hostsDiscovered = 0, hosts = emptyList()
            )
        )
        PrinterNetworkTools.sweepEngine = nothing
        val nothingSweep = runBlocking {
            PrinterNetworkTools.scanSubnet(
                context = RuntimeEnvironment.getApplication(),
                settings = settings(),
                networkKind = "private",
                networkConfirmed = true,
                noticeAcknowledged = true
            )
        }
        assertEquals("NO_USABLE_INTERFACE", nothingSweep.refusalCode)
        assertEquals("noActiveInterfaceNamed", nothingSweep.refusalDetail)
        assertFalse(failedSweep.refusalCode == nothingSweep.refusalCode)
    }
}
