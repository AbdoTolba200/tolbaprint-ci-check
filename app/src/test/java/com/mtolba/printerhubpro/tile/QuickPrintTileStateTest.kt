package com.mtolba.printerhubpro.tile

import android.service.quicksettings.Tile
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.54: the Quick Settings tile shows the default printer's state.
 *
 * The assertions are about what the tile reports, not about a class existing: for each state a
 * printer can be in, which tile state the user sees, which fact the tile words, and which printer
 * it names. The four honest cases the row turns on are here too — nothing saved, nothing chosen as
 * default, the default unreachable, and a default that does not report its state — because the
 * failure this test exists to prevent is all of them looking the same as "inactive".
 */
class QuickPrintTileStateTest {

    private fun printer(
        name: String = "Office LaserJet",
        ip: String = "192.168.1.10",
        customName: String = "",
        isDefault: Boolean = false,
        status: String = "UNKNOWN",
    ) = PrinterDevice(
        name = name,
        ip = ip,
        customName = customName,
        isDefault = isDefault,
        status = status,
    )

    @Test
    fun `online default printer is an active tile naming that printer`() {
        val snapshot = QuickPrintTile.snapshotFor(
            listOf(printer(isDefault = true, status = "ONLINE"))
        )
        assertEquals(QuickPrintTileStatus.ACTIVE, snapshot.status)
        assertEquals(QuickPrintTileReason.ONLINE, snapshot.reason)
        assertEquals("Office LaserJet", snapshot.printerName)
    }

    @Test
    fun `busy and degraded are active, each with its own reason`() {
        val busy = QuickPrintTile.snapshotFor(listOf(printer(isDefault = true, status = "BUSY")))
        val degraded = QuickPrintTile.snapshotFor(listOf(printer(isDefault = true, status = "DEGRADED")))

        assertEquals(QuickPrintTileStatus.ACTIVE, busy.status)
        assertEquals(QuickPrintTileReason.BUSY, busy.reason)
        assertEquals(QuickPrintTileStatus.ACTIVE, degraded.status)
        assertEquals(QuickPrintTileReason.DEGRADED, degraded.reason)
        assertNotEquals(busy.reason, degraded.reason)
    }

    @Test
    fun `an unreachable default printer is inactive and says so`() {
        val snapshot = QuickPrintTile.snapshotFor(
            listOf(printer(isDefault = true, status = "OFFLINE"))
        )
        assertEquals(QuickPrintTileStatus.INACTIVE, snapshot.status)
        assertEquals(QuickPrintTileReason.OFFLINE, snapshot.reason)
        // The tile still names the printer it is reporting on, so the user knows which one is down.
        assertEquals("Office LaserJet", snapshot.printerName)
    }

    @Test
    fun `an unreachable printer reported as unreachable is the same fact as offline`() {
        val snapshot = QuickPrintTile.snapshotFor(
            listOf(printer(isDefault = true, status = "UNREACHABLE"))
        )
        assertEquals(QuickPrintTileStatus.INACTIVE, snapshot.status)
        assertEquals(QuickPrintTileReason.OFFLINE, snapshot.reason)
    }

    @Test
    fun `a default printer that reports no state is not shown as inactive-without-reason`() {
        val notReported = QuickPrintTile.snapshotFor(listOf(printer(isDefault = true, status = "")))
        val unsupported = QuickPrintTile.snapshotFor(
            listOf(printer(isDefault = true, status = "UNSUPPORTED"))
        )
        val unknown = QuickPrintTile.snapshotFor(listOf(printer(isDefault = true, status = "UNKNOWN")))

        assertEquals(QuickPrintTileStatus.INACTIVE, notReported.status)
        assertEquals(QuickPrintTileReason.STATE_NOT_REPORTED, notReported.reason)
        assertEquals(QuickPrintTileReason.STATE_UNSUPPORTED, unsupported.reason)
        assertEquals(QuickPrintTileReason.STATE_UNKNOWN, unknown.reason)
        // "nothing reported", "does not report" and "we do not know" are three different answers.
        assertEquals(
            3,
            setOf(notReported.reason, unsupported.reason, unknown.reason).size
        )
    }

    @Test
    fun `printers saved but none chosen as default is its own case`() {
        val snapshot = QuickPrintTile.snapshotFor(
            listOf(printer(name = "A", status = "ONLINE"), printer(name = "B", status = "ONLINE"))
        )
        assertEquals(QuickPrintTileStatus.INACTIVE, snapshot.status)
        assertEquals(QuickPrintTileReason.NO_DEFAULT_PRINTER, snapshot.reason)
        // No printer is named: the tile does not adopt the first printer it finds.
        assertEquals("", snapshot.printerName)
    }

    @Test
    fun `no saved printers makes the tile unavailable, not inactive`() {
        val snapshot = QuickPrintTile.snapshotFor(emptyList())
        assertEquals(QuickPrintTileStatus.UNAVAILABLE, snapshot.status)
        assertEquals(QuickPrintTileReason.NO_PRINTERS, snapshot.reason)
        assertEquals("", snapshot.printerName)
    }

    @Test
    fun `an unreadable printer list says so instead of claiming there are no printers`() {
        val snapshot = QuickPrintTile.unreadable()
        assertEquals(QuickPrintTileStatus.UNAVAILABLE, snapshot.status)
        assertEquals(QuickPrintTileReason.STATE_UNREADABLE, snapshot.reason)
        assertNotEquals(QuickPrintTileReason.NO_PRINTERS, snapshot.reason)
    }

    @Test
    fun `the default printer wins wherever it sits in the list`() {
        val printers = listOf(
            printer(name = "A", status = "OFFLINE"),
            printer(name = "B", status = "ONLINE", isDefault = true),
            printer(name = "C", status = "OFFLINE"),
        )
        val snapshot = QuickPrintTile.snapshotFor(printers)
        assertEquals("B", snapshot.printerName)
        assertEquals(QuickPrintTileStatus.ACTIVE, snapshot.status)

        val reversed = QuickPrintTile.snapshotFor(printers.reversed())
        assertEquals(snapshot, reversed)
    }

    @Test
    fun `another printer being online does not make the tile active`() {
        val snapshot = QuickPrintTile.snapshotFor(
            listOf(
                printer(name = "A", status = "ONLINE"),
                printer(name = "B", status = "OFFLINE", isDefault = true),
            )
        )
        assertEquals(QuickPrintTileStatus.INACTIVE, snapshot.status)
        assertEquals(QuickPrintTileReason.OFFLINE, snapshot.reason)
    }

    @Test
    fun `the user's own name for the printer is the one the tile shows`() {
        val snapshot = QuickPrintTile.snapshotFor(
            listOf(printer(name = "HP LaserJet 400", customName = "غرفة الاجتماعات", isDefault = true, status = "ONLINE"))
        )
        assertEquals("غرفة الاجتماعات", snapshot.printerName)
    }

    @Test
    fun `a printer with no name at all falls back to its address, never to an empty label`() {
        val snapshot = QuickPrintTile.snapshotFor(
            listOf(printer(name = "", ip = "192.168.1.77", isDefault = true, status = "ONLINE"))
        )
        assertEquals("192.168.1.77", snapshot.printerName)
    }

    @Test
    fun `each decision maps onto the platform tile state it means`() {
        assertEquals(Tile.STATE_ACTIVE, QuickPrintTile.tileStateFor(QuickPrintTileStatus.ACTIVE))
        assertEquals(Tile.STATE_INACTIVE, QuickPrintTile.tileStateFor(QuickPrintTileStatus.INACTIVE))
        assertEquals(
            Tile.STATE_UNAVAILABLE,
            QuickPrintTile.tileStateFor(QuickPrintTileStatus.UNAVAILABLE)
        )
        // Three decisions, three different platform states: no case reuses another's state.
        val mapped = QuickPrintTileStatus.entries.map { QuickPrintTile.tileStateFor(it) }
        assertEquals(3, mapped.toSet().size)
        assertTrue(mapped.contains(Tile.STATE_ACTIVE))
    }
}
