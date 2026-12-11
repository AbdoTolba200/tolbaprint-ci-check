package com.mtolba.printerhubpro.tile

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * Row 51.61: what the quick-print door does before it opens the print flow.
 *
 * The door used to open the flow unconditionally. The widget already knew the answer - [QuickPrintTile] reads the
 * default printer's own state and words it - but the tap carried nothing, so a person could press it with no
 * printer saved, or with the default unplugged, and every step behaved like a tap that was about to print.
 *
 * The rule is the one the rest of the app follows: refuse on knowledge, defer on ignorance.
 *  - REFUSE when the app knows there is nothing to print on, or knows the printer cannot be reached: no printer
 *    saved, no default chosen, or the default reported itself offline.
 *  - DEFER when the app does not know. A printer that has not reported, a state it does not support, an unknown
 *    state, and a store that could not be read are all "I could not check" - and a door that refuses on "I could
 *    not check" is a door that refuses when the phone was busy.
 *  - PROCEED when the printer said it can take the job: online, busy, or degraded.
 *
 * The decision delegates to [QuickPrintTile.snapshotFor] and does not re-read anything, so the widget, the tile
 * and the door cannot disagree about the same printer - one answer in one place, which is the whole point.
 *
 * [decide] is pure and takes plain values, so every case below is a JVM test with no device.
 */
enum class QuickPrintDoorAnswer {
    PROCEED,

    /** The app does not know: the flow opens as it always did, and nothing about it changes. */
    DEFER,

    /** The app knows: the flow says what is true and what to do, and nothing is attempted. */
    REFUSE,
}

/**
 * [reason] is the tile's own vocabulary, so the surface that words it is the one the widget already uses.
 * Empty only for [QuickPrintDoorAnswer.PROCEED]... and it is never empty in practice: the tile always names a
 * reason, and [QuickPrintDoor] keeps it for the log even when the answer is to proceed.
 */
data class QuickPrintDoorDecision(
    val answer: QuickPrintDoorAnswer,
    val reason: QuickPrintTileReason,
    val printerName: String = "",
    /** Which condition [QuickPrintTileReason.NEEDS_ATTENTION] is about: JAMMED, PAPER_EMPTY or ERROR. */
    val condition: String = "",
)

object QuickPrintDoor {

    /** The door's answer for the stored printers, in whatever order they arrived. */
    fun decide(printers: List<PrinterDevice>): QuickPrintDoorDecision = decide(QuickPrintTile.snapshotFor(printers))

    /**
     * The stored printers could not be read at all. Ignorance, not knowledge: the app failed to check, so the
     * door defers. The widget still paints the failure, because a surface that says nothing is worse than one
     * that says it could not read.
     */
    fun unreadable(): QuickPrintDoorDecision = decide(QuickPrintTile.unreadable())

    fun decide(snapshot: QuickPrintTileSnapshot): QuickPrintDoorDecision {
        val answer = when (snapshot.reason) {
            // Known: nothing to print on, or the printer said it cannot be reached.
            QuickPrintTileReason.NO_PRINTERS,
            QuickPrintTileReason.NO_DEFAULT_PRINTER,
            QuickPrintTileReason.OFFLINE,
            // The printer answered and the answer was "not now". The app checked and was told, which is knowledge
            // like OFFLINE is - STATE_UNKNOWN is for when it could not check at all.
            QuickPrintTileReason.NEEDS_ATTENTION -> QuickPrintDoorAnswer.REFUSE

            // Not known: the app must not refuse on a question it could not ask.
            QuickPrintTileReason.STATE_NOT_REPORTED,
            QuickPrintTileReason.STATE_UNSUPPORTED,
            QuickPrintTileReason.STATE_UNKNOWN,
            QuickPrintTileReason.STATE_UNREADABLE -> QuickPrintDoorAnswer.DEFER

            // The printer said it can take the job.
            QuickPrintTileReason.ONLINE,
            QuickPrintTileReason.BUSY,
            QuickPrintTileReason.DEGRADED -> QuickPrintDoorAnswer.PROCEED
        }
        return QuickPrintDoorDecision(answer, snapshot.reason, snapshot.printerName, snapshot.condition)
    }
}
