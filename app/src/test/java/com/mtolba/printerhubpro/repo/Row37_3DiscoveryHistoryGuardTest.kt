package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 37.3, the half the page is missing: a printer that is ALREADY saved must not add a
 * discovery-history row when it is discovered again.
 *
 * What this test pins, and the line each assertion fails at:
 *  - a first-time discovery writes one discovery row. Fails at the `assertEquals("a first-time
 *    discovery ...", 1, recorded.size)` line if the record path stops writing (a change in
 *    recordDiscoveryHistory or in HistoryRecordMapper.isDiscoveryDuplicate).
 *  - the same device, re-discovered on a new address with a fresh candidate id, writes NO row.
 *    Fails at the `assertTrue("an already-saved printer ...", rediscovered.isEmpty())` line if
 *    the `if (existing != null) return` guard at PrinterRepository.kt:2933 is removed. The call
 *    would then reach the per-minute dedupe at :2943, which cannot stop it: the fresh candidate
 *    carries an id nothing has been recorded for, so the persisted lookup for that id is 0.
 *
 * What this test does NOT cover:
 *  - the one-saved-row merge itself (same MAC, new address, favorite and default kept). Row 3.2
 *    already pins that in Row3_2DiscoveryFeaturesTest, and a second test of it would add no
 *    proof.
 *  - the one-per-minute dedupe at :2943 for a repeated id. Reaching it needs a clock the test
 *    cannot move, and the guard above it returns first on every path reachable from here.
 *  - the History screen's presentation of these rows (the Flutter bridge mapping in
 *    PrinterRepository.discoveryHistory beyond the two fields read here).
 *  - a candidate that reports neither MAC nor serial: it matches no saved row, so it is a new
 *    discovery by definition and takes the recording path.
 *
 * Room + DataStore under Robolectric, native SQLite, same setup as PrinterRepositoryOpsTest and
 * Row3_2DiscoveryFeaturesTest. The database is file-backed and shared across test methods, so
 * this scenario owns its own addresses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row37_3DiscoveryHistoryGuardTest {

    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()

    private fun newRepo(): PrinterRepository =
        PrinterRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun `an already saved printer writes no discovery history row when rediscovered`(): Unit = runBlocking {
        val mac = "aa:bb:cc:00:73:10"
        val firstIp = "192.168.73.10"
        val secondIp = "192.168.73.11"
        val repo = newRepo()

        assertTrue(repo.saveDiscoveredPrinter(
            PrinterDevice(
                id = "row37-3-first-candidate",
                name = "Guard Printer",
                ip = firstIp,
                endpointHost = firstIp,
                macHint = mac,
                ippSupported = true
            )
        ))
        val recorded = repo.discoveryHistory(200).filter { it["ip"] == firstIp }
        assertEquals("a first-time discovery must leave exactly one history row", 1, recorded.size)

        // Same device after a new DHCP lease: new address, fresh candidate id, and a new
        // repository instance so the in-memory dedupe map starts empty. Only the guard above
        // that map can stop the second write.
        val fresh = newRepo()
        assertTrue(fresh.saveDiscoveredPrinter(
            PrinterDevice(
                id = "row37-3-second-candidate",
                name = "Guard Printer",
                ip = secondIp,
                endpointHost = secondIp,
                macHint = mac,
                ippSupported = true
            )
        ))
        val rediscovered = fresh.discoveryHistory(200).filter { it["ip"] == secondIp }
        assertTrue(
            "an already-saved printer must not add a discovery history row, got $rediscovered",
            rediscovered.isEmpty()
        )

        fresh.printers.first().firstOrNull { it.macHint == mac }?.let { fresh.deletePrinter(it.id) }
    }
}
