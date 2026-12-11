package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.network.AndroidDiscoveryTools
import com.mtolba.printerhubpro.network.DiscoveryIdentityMerge
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 3.2: automatic discovery, manual discovery, rescan, discovery history, duplicate printer
 * detection, printer identity matching, saved / default / favorite printers. Same Robolectric and
 * native-SQLite setup as PrinterRepositoryOpsTest; every scenario uses its own addresses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row3_2DiscoveryFeaturesTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun newRepo(): PrinterRepository =
        PrinterRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    private suspend fun rowsWithMac(repo: PrinterRepository, mac: String) =
        repo.printers.first().filter { it.macHint == mac }

    @Test fun aPrinterThatMovedAddressIsTheSameSavedPrinterWithItsFavoriteAndDefault() = runBlocking {
        val repo = newRepo()
        val mac = "aa:bb:cc:00:61:10"
        assertTrue(repo.saveDiscoveredPrinter(
            PrinterDevice(name = "Moved Printer", ip = "192.168.61.10", endpointHost = "192.168.61.10", macHint = mac, ippSupported = true)
        ))
        val first = rowsWithMac(repo, mac).single()
        repo.toggleFavorite(first.id)
        repo.setDefaultPrinter(first.id)

        // Re-discovered after a new DHCP lease: same MAC, new address, a fresh candidate id.
        assertTrue(repo.saveDiscoveredPrinter(
            PrinterDevice(name = "Moved Printer", ip = "192.168.61.99", endpointHost = "192.168.61.99", macHint = mac, ippSupported = true)
        ))
        val after = rowsWithMac(repo, mac)
        assertEquals("the same device must stay one saved row", 1, after.size)
        assertEquals(first.id, after.single().id)
        assertEquals("192.168.61.99", after.single().ip)
        assertTrue(after.single().isFavorite)
        assertTrue(after.single().isDefault)
        repo.deletePrinter(first.id)
    }

    @Test fun rediscoveryAtTheSameAddressKeepsOneRowAndOneHistoryEntry() = runBlocking {
        val repo = newRepo()
        val ip = "192.168.62.10"
        assertTrue(repo.saveDiscoveredPrinter(PrinterDevice(name = "Twice Seen", ip = ip, endpointHost = ip)))
        assertTrue(repo.saveDiscoveredPrinter(PrinterDevice(name = "Twice Seen", ip = ip, endpointHost = ip)))
        val rows = repo.printers.first().filter { it.ip == ip }
        assertEquals(1, rows.size)
        assertEquals(1, repo.discoveryHistory(limit = 200).count { it["ip"] == ip })
        repo.deletePrinter(rows.single().id)
    }

    @Test fun printersThatReportedNoIdentityAreNeverMergedByGuess() = runBlocking {
        val repo = newRepo()
        assertTrue(repo.saveDiscoveredPrinter(PrinterDevice(name = "Unknown A", ip = "192.168.63.10", endpointHost = "192.168.63.10")))
        assertTrue(repo.saveDiscoveredPrinter(PrinterDevice(name = "Unknown B", ip = "192.168.63.11", endpointHost = "192.168.63.11")))
        val rows = repo.printers.first().filter { it.ip in setOf("192.168.63.10", "192.168.63.11") }
        assertEquals(2, rows.size)
        rows.forEach { repo.deletePrinter(it.id) }
    }

    @Test fun twoCandidatesWithTheSameMacOrSerialCollapseBeforeSaving() {
        val a = PrinterDevice(name = "P", ip = "192.168.64.10", macHint = "AA-BB-CC-00-64-10")
        val b = PrinterDevice(name = "P", ip = "192.168.64.11", macHint = "aa:bb:cc:00:64:10")
        assertEquals(1, DiscoveryIdentityMerge.collapseSameDevice(listOf(a, b)).size)
        val s1 = PrinterDevice(name = "S", ip = "192.168.64.20", serialHint = "SN-9981")
        val s2 = PrinterDevice(name = "S", ip = "192.168.64.21", serialHint = "sn-9981")
        assertEquals(1, DiscoveryIdentityMerge.collapseSameDevice(listOf(s1, s2)).size)
        val n1 = PrinterDevice(name = "N", ip = "192.168.64.30")
        val n2 = PrinterDevice(name = "N", ip = "192.168.64.31")
        assertEquals(2, DiscoveryIdentityMerge.collapseSameDevice(listOf(n1, n2)).size)
    }

    @Test fun savedRowForSameDeviceMatchesOnIdentityOnly() = runBlocking {
        val repo = newRepo()
        val mac = "aa:bb:cc:00:65:10"
        assertTrue(repo.saveDiscoveredPrinter(PrinterDevice(name = "Known", ip = "192.168.65.10", endpointHost = "192.168.65.10", macHint = mac)))
        val saved = rowsWithMac(repo, mac).single()
        val same = repo.savedRowForSameDevice(PrinterDevice(name = "Known", ip = "192.168.65.77", macHint = mac))
        assertNotNull(same)
        assertEquals(saved.id, same!!.id)
        assertEquals(null, repo.savedRowForSameDevice(PrinterDevice(name = "Known", ip = "192.168.65.78")))
        assertEquals(null, repo.savedRowForSameDevice(PrinterDevice(name = "Other", ip = "192.168.65.79", macHint = "aa:bb:cc:00:65:99")))
        repo.deletePrinter(saved.id)
    }

    @Test fun automaticDiscoveryHonoursEveryChannelSwitchAndCancellation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val allOff = AppSettings(
            lanDiscoveryEnabled = false,
            mdnsEnabled = false,
            wifiDirectEnabled = false,
            bluetoothDiscoveryEnabled = false,
            nfcDiscoveryEnabled = false,
            usbDiscoveryEnabled = false,
        )
        // The gate is the engine's answer, and the engine is not on a JVM: pass the decision it
        // would give on a confirmed private network. This test is about which channels run.
        val trust = RustNetBridge.NetworkTrustEvaluation(
            evaluated = true,
            decision = "ALLOW",
            networkId = "test-private-net",
            readable = true,
            mayConnectAutomatically = true,
            sweepNetworkKind = "private",
            networkConfirmed = true,
            scanNoticeKey = "",
            maxHosts = 254,
            minProbeGapMs = 5
        )
        assertTrue(AndroidDiscoveryTools.discoverAll(context, allOff, trustDecision = trust).devices.isEmpty())
        // Cancelled before the first channel: nothing runs and nothing is returned.
        assertTrue(AndroidDiscoveryTools.discoverAll(context, AppSettings(), isCancelled = { true }, trustDecision = trust).devices.isEmpty())
    }

    @Test fun rescanClearsAStaleCancelAndReportsOnlyARealCancel() {
        val controller = DiscoveryScanController()
        assertFalse(controller.cancel())
        controller.begin()
        assertFalse("a stale cancel must not stop the next scan", controller.isCancelled)
        assertTrue(controller.isScanInFlight)
        assertTrue(controller.cancel())
        assertTrue(controller.isCancelled)
        controller.end()
        assertFalse(controller.isScanInFlight)
        controller.begin()
        assertFalse(controller.isCancelled)
    }
}
