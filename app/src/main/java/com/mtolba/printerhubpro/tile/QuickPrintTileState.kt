package com.mtolba.printerhubpro.tile

import android.service.quicksettings.Tile
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.onlineState

/**
 * Spec row 50.54: what the Quick Settings tile says about the default printer.
 *
 * The platform gives a tile three states and the app has one subject (the default printer), so the
 * whole decision lives here: which state, which printer it names, and which fact the tile words.
 * [QuickPrintTileService] only paints the answer, which keeps every case below a plain JVM test,
 * including the ones a device cannot easily be put into.
 *
 * The honest cases, none of which may collapse into "INACTIVE because nothing was read":
 *  - no printer saved at all            -> UNAVAILABLE, NO_PRINTERS
 *  - printers saved, none is default    -> INACTIVE,    NO_DEFAULT_PRINTER
 *  - the default cannot be reached      -> INACTIVE,    OFFLINE
 *  - the default reports no state       -> INACTIVE,    STATE_NOT_REPORTED or STATE_UNSUPPORTED
 *  - the stored state could not be read -> UNAVAILABLE, STATE_UNREADABLE
 *
 * The three platform states are used for what they mean, not as a bucket: ACTIVE only while the
 * default printer is online, busy or degraded (a printer that can take the job), UNAVAILABLE only
 * when there is nothing to print on or nothing could be read, and INACTIVE for the rest.
 */
enum class QuickPrintTileStatus { ACTIVE, INACTIVE, UNAVAILABLE }

/** The one fact the tile reports. The service turns it into words; nothing here is guessed. */
enum class QuickPrintTileReason {
    ONLINE,
    BUSY,
    DEGRADED,
    OFFLINE,
    STATE_NOT_REPORTED,
    STATE_UNSUPPORTED,
    STATE_UNKNOWN,
    NO_DEFAULT_PRINTER,
    NO_PRINTERS,
    STATE_UNREADABLE,
}

/**
 * [printerName] is the printer the tile speaks for, empty when it speaks for none (no printer
 * saved, no default chosen, or the stored printers could not be read).
 */
data class QuickPrintTileSnapshot(
    val status: QuickPrintTileStatus,
    val reason: QuickPrintTileReason,
    val printerName: String = "",
)

object QuickPrintTile {

    /** The tile's answer for the printers the app has stored, in whatever order they arrived. */
    fun snapshotFor(printers: List<PrinterDevice>): QuickPrintTileSnapshot {
        if (printers.isEmpty()) {
            return QuickPrintTileSnapshot(QuickPrintTileStatus.UNAVAILABLE, QuickPrintTileReason.NO_PRINTERS)
        }
        val default = printers.firstOrNull { it.isDefault }
            ?: return QuickPrintTileSnapshot(
                QuickPrintTileStatus.INACTIVE,
                QuickPrintTileReason.NO_DEFAULT_PRINTER
            )
        val reason = when (default.onlineState()) {
            PrinterOnlineState.ONLINE -> QuickPrintTileReason.ONLINE
            PrinterOnlineState.BUSY -> QuickPrintTileReason.BUSY
            PrinterOnlineState.DEGRADED -> QuickPrintTileReason.DEGRADED
            PrinterOnlineState.OFFLINE -> QuickPrintTileReason.OFFLINE
            PrinterOnlineState.NOT_REPORTED -> QuickPrintTileReason.STATE_NOT_REPORTED
            PrinterOnlineState.UNSUPPORTED -> QuickPrintTileReason.STATE_UNSUPPORTED
            PrinterOnlineState.UNKNOWN -> QuickPrintTileReason.STATE_UNKNOWN
        }
        val status = when (reason) {
            QuickPrintTileReason.ONLINE,
            QuickPrintTileReason.BUSY,
            QuickPrintTileReason.DEGRADED -> QuickPrintTileStatus.ACTIVE
            else -> QuickPrintTileStatus.INACTIVE
        }
        return QuickPrintTileSnapshot(status, reason, default.tileName())
    }

    /** The tile the stored printers could not be read at all: said out loud, not shown as empty. */
    fun unreadable(): QuickPrintTileSnapshot =
        QuickPrintTileSnapshot(QuickPrintTileStatus.UNAVAILABLE, QuickPrintTileReason.STATE_UNREADABLE)

    /** The platform state for a decision. Tile's constants are compile-time ints, so this is testable. */
    fun tileStateFor(status: QuickPrintTileStatus): Int = when (status) {
        QuickPrintTileStatus.ACTIVE -> Tile.STATE_ACTIVE
        QuickPrintTileStatus.INACTIVE -> Tile.STATE_INACTIVE
        QuickPrintTileStatus.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
    }
}

/** The name the user gave the printer, else the one discovery found, else the address it answers on. */
internal fun PrinterDevice.tileName(): String = customName.ifBlank { name }.ifBlank { ip }.trim()
