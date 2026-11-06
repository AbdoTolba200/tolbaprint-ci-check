package com.mtolba.printerhubpro.service

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM regression tests for the diff engine that feeds the system print dialog
 * ([PrinterSessionDiffer.diff]) over FAKE repository printer lists — the same shape
 * the discovery session receives from PrinterRepository.printers (Room observeAll).
 *
 * Framework contract encoded here (AOSP PrinterDiscoverySession): the API has no
 * updatePrinters; "adding an already added printer updates it", and the framework
 * only forwards genuinely new/changed printers. So:
 *  - new ids -> diff.added      (delivered via addPrinters)
 *  - changed content for known ids -> diff.updated (also delivered via addPrinters)
 *  - disappeared ids -> diff.removedIds (delivered via removePrinters)
 */
class PrinterSessionDifferTest {

    private val now = 1_735_000_000_000L
    private val fresh = now - 30_000L

    private fun printer(
        id: String,
        name: String,
        ip: String = "192.168.1.$id",
        reachabilityTruth: String = "REACHABLE",
        onlineTruth: String = "ONLINE",
        lastPingOk: Boolean = true,
        lastSeen: Long = fresh,
        customName: String = "",
        ignored: Boolean = false,
        supportedColorModes: String = "MONO",
        supportedPaperSizes: String = "A4,LETTER",
        supportedDuplexModes: String = "SIMPLEX"
    ): PrinterDevice = PrinterDevice(
        id = id,
        name = name,
        ip = ip,
        customName = customName,
        ignored = ignored,
        reachabilityTruth = reachabilityTruth,
        onlineTruth = onlineTruth,
        lastPingOk = lastPingOk,
        lastSeen = lastSeen,
        supportedColorModes = supportedColorModes,
        supportedPaperSizes = supportedPaperSizes,
        supportedDuplexModes = supportedDuplexModes
    )

    /** The exact mapping the service applies to repository lists. */
    private fun snapshotList(repo: List<PrinterDevice>): List<PrinterSessionSnapshot> =
        repo.filter { PrintServiceMapping.includePrinterInSession(it) }
            .map { PrintServiceMapping.toSessionSnapshot(it, now) }

    private fun byId(snapshots: List<PrinterSessionSnapshot>): Map<String, PrinterSessionSnapshot> =
        snapshots.associateBy { it.printerId }

    // ---- Add / update / remove over a fake repo snapshot list ----

    @Test
    fun `first snapshot of a fake repo list is all adds`() {
        val repo = listOf(
            printer("p1", "HP LaserJet"),
            printer("p2", "Epson EcoTank"),
            printer("p3", "Brother HL", reachabilityTruth = "UNKNOWN", onlineTruth = "UNKNOWN", lastPingOk = false)
        )
        val diff = PrinterSessionDiffer.diff(emptyMap(), snapshotList(repo))
        assertEquals(3, diff.added.size)
        assertTrue(diff.updated.isEmpty())
        assertTrue(diff.removedIds.isEmpty())
        // The offline printer is still delivered — but with the truthful status.
        val offline = diff.added.first { it.printerId == "p3" }
        assertEquals("UNAVAILABLE", offline.statusToken)
        assertEquals("Brother HL", offline.displayName)
    }

    @Test
    fun `identical second snapshot produces no framework traffic`() {
        val repo = listOf(printer("p1", "HP LaserJet"), printer("p2", "Epson EcoTank"))
        val previous = byId(snapshotList(repo))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(repo))
        assertTrue(diff.added.isEmpty())
        assertTrue(diff.updated.isEmpty())
        assertTrue(diff.removedIds.isEmpty())
    }

    @Test
    fun `printer added to the repo appears as an add`() {
        val first = listOf(printer("p1", "HP LaserJet"))
        val second = listOf(printer("p1", "HP LaserJet"), printer("p2", "Canon PIXMA"))

        val previous = byId(snapshotList(first))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(second))
        assertEquals(listOf("p2"), diff.added.map { it.printerId })
        assertTrue(diff.updated.isEmpty())
        assertTrue(diff.removedIds.isEmpty())
    }

    @Test
    fun `printer removed from the repo is removed from the session`() {
        val first = listOf(printer("p1", "HP LaserJet"), printer("p2", "Canon PIXMA"))
        val second = listOf(printer("p1", "HP LaserJet"))

        val previous = byId(snapshotList(first))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(second))
        assertEquals(listOf("p2"), diff.removedIds)
        assertTrue(diff.added.isEmpty())
        assertTrue(diff.updated.isEmpty())
    }

    @Test
    fun `printer renamed in the repo is delivered as an update with the new real name`() {
        val first = listOf(printer("p1", "HP LaserJet"))
        val second = listOf(printer("p1", "HP M404dn"))

        val previous = byId(snapshotList(first))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(second))
        assertTrue(diff.added.isEmpty())
        assertEquals(listOf("p1"), diff.updated.map { it.printerId })
        assertEquals("HP M404dn", diff.updated.single().displayName)
    }

    @Test
    fun `state change from online to offline flips the status through update`() {
        val first = listOf(printer("p1", "HP LaserJet", onlineTruth = "ONLINE"))
        // Genuinely offline: reachability UNREACHABLE too. A printer that is still
        // REACHABLE keeps the honest IDLE status even when onlineTruth says OFFLINE.
        val second = listOf(
            printer(
                "p1", "HP LaserJet",
                reachabilityTruth = "UNREACHABLE",
                onlineTruth = "OFFLINE",
                lastPingOk = false
            )
        )

        val previous = byId(snapshotList(first))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(second))
        assertEquals(listOf("p1"), diff.updated.map { it.printerId })
        assertEquals("IDLE", previous["p1"]!!.statusToken)
        assertEquals("UNAVAILABLE", diff.updated.single().statusToken)
    }

    @Test
    fun `capability change is detected as an update`() {
        val first = listOf(printer("p1", "HP LaserJet", supportedColorModes = "MONO"))
        val second = listOf(printer("p1", "HP LaserJet", supportedColorModes = "MONO,COLOR"))

        val previous = byId(snapshotList(first))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(second))
        assertEquals(listOf("p1"), diff.updated.map { it.printerId })
        assertFalse(previous["p1"]!!.colorSupported)
        assertTrue(diff.updated.single().colorSupported)
    }

    @Test
    fun `ignored printer disappears from the session without a repo delete`() {
        val first = listOf(printer("p1", "HP LaserJet"), printer("p2", "Canon PIXMA"))
        val second = listOf(printer("p1", "HP LaserJet"), printer("p2", "Canon PIXMA", ignored = true))

        val previous = byId(snapshotList(first))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(second))
        assertEquals(listOf("p2"), diff.removedIds)
        assertTrue(diff.added.isEmpty())
        assertTrue(diff.updated.isEmpty())
    }

    @Test
    fun `stale truth triggers a status update without any repo mutation`() {
        val freshList = listOf(printer("p1", "HP LaserJet", lastSeen = now - 30_000))
        val staleList = listOf(printer("p1", "HP LaserJet", lastSeen = now - PrintServiceMapping.STALE_LAST_SEEN_MS - 1))

        val previous = byId(snapshotList(freshList))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(staleList))
        assertEquals(listOf("p1"), diff.updated.map { it.printerId })
        assertEquals("IDLE", previous["p1"]!!.statusToken)
        assertEquals("UNAVAILABLE", diff.updated.single().statusToken)
    }

    @Test
    fun `empty repo list removes every advertised printer`() {
        val previous = byId(snapshotList(listOf(printer("p1", "HP LaserJet"), printer("p2", "Canon"))))
        val diff = PrinterSessionDiffer.diff(previous, snapshotList(emptyList()))
        assertTrue(diff.added.isEmpty())
        assertTrue(diff.updated.isEmpty())
        assertEquals(listOf("p1", "p2"), diff.removedIds)
    }

    // ---- Defensive behavior ----

    @Test
    fun `duplicate ids in one snapshot keep the last entry`() {
        // snapshotList maps 1:1 (2 entries); the DEDUPE happens inside the differ,
        // where the last entry for an id wins.
        val snapshots = snapshotList(listOf(printer("p1", "HP LaserJet"), printer("p1", "HP M404dn")))
        assertEquals(2, snapshots.size)
        val diff = PrinterSessionDiffer.diff(emptyMap(), snapshots)
        assertEquals(1, diff.added.size)
        assertEquals("HP M404dn", diff.added.single().displayName)
    }

    @Test
    fun `blank printer ids never reach the framework`() {
        val diff = PrinterSessionDiffer.diff(
            emptyMap(),
            listOf(
                PrinterSessionSnapshot("", "Ghost", "desc", "IDLE", listOf("A4"), "A4", false, false, false, false, 300)
            )
        )
        assertTrue(diff.added.isEmpty())
    }

    @Test
    fun `reconcile after a stopped-discovery window delivers adds updates and removals`() {
        // Delivered while the dialog was open.
        val delivered = byId(
            snapshotList(
                listOf(
                    printer("p1", "HP LaserJet"),
                    printer("p2", "Canon PIXMA", onlineTruth = "ONLINE")
                )
            )
        )
        // Repo state changed while discovery was stopped: p2 went offline (genuinely
        // unreachable, so the truthful status flips to UNAVAILABLE), p3 added.
        val freshRepo = listOf(
            printer("p1", "HP LaserJet"),
            printer(
                "p2", "Canon PIXMA",
                reachabilityTruth = "UNREACHABLE",
                onlineTruth = "OFFLINE",
                lastPingOk = false
            ),
            printer("p3", "Brother HL")
        )
        val diff = PrinterSessionDiffer.diff(delivered, snapshotList(freshRepo))
        assertEquals(listOf("p3"), diff.added.map { it.printerId })
        assertEquals(listOf("p2"), diff.updated.map { it.printerId })
        assertEquals("UNAVAILABLE", diff.updated.single().statusToken)
        assertTrue(diff.removedIds.isEmpty())
    }
}
