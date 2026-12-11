package com.mtolba.printerhubpro.widget

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.tile.QuickPrintTile
import com.mtolba.printerhubpro.tile.QuickPrintTileReason
import com.mtolba.printerhubpro.tile.QuickPrintTileSnapshot

/**
 * Row 50.53: what the home-screen widget says before anyone taps it.
 *
 * The widget used to be a button and nothing else: it named no printer, said nothing about the one
 * Quick Print would use, and its refresh re-ran the same static view. A person could tap it with no
 * printer saved, or with the default printer unplugged, and the widget looked exactly like a widget
 * that was about to print.
 *
 * The decision is the tile's (row 50.54, [QuickPrintTile]) because it is the same question about the
 * same default printer, and a second copy would be a second answer. What this adds is what the widget
 * shows: the printer's name with the fact, or the fact alone when there is no printer to name. The
 * provider turns the reason into words, so every case below is a plain JVM test.
 */
enum class QuickPrintWidgetLine {
    /** "<printer> · <fact>": there is a default printer and it is named. */
    PRINTER_AND_FACT,

    /** "<fact>" alone: nothing saved, nothing chosen as default, or the store could not be read. */
    FACT_ONLY,
}

data class QuickPrintWidgetState(
    val line: QuickPrintWidgetLine,
    val reason: QuickPrintTileReason,
    val printerName: String = "",
    /** Which condition [QuickPrintTileReason.NEEDS_ATTENTION] is about. Empty for every other reason. */
    val condition: String = "",
) {
    /** The line as the user reads it, once the provider has the fact in words. */
    fun text(fact: String): String = if (printerName.isEmpty()) fact else "$printerName · $fact"
}

object QuickPrintWidget {

    /** The widget's answer for the printers the app has stored, in whatever order they arrived. */
    fun stateFor(printers: List<PrinterDevice>): QuickPrintWidgetState = from(QuickPrintTile.snapshotFor(printers))

    /** The stored printers could not be read at all: said out loud, never shown as "no printers". */
    fun unreadable(): QuickPrintWidgetState = from(QuickPrintTile.unreadable())

    private fun from(snapshot: QuickPrintTileSnapshot): QuickPrintWidgetState = QuickPrintWidgetState(
        line = if (snapshot.printerName.isEmpty()) QuickPrintWidgetLine.FACT_ONLY else QuickPrintWidgetLine.PRINTER_AND_FACT,
        reason = snapshot.reason,
        printerName = snapshot.printerName,
        condition = snapshot.condition,
    )
}

/**
 * Row 50.53: the last jobs, as the widget shows them - the printer each went to, and what happened.
 *
 * One line per job, newest first, at most [WidgetRefresh.RECENT_JOB_COUNT] of them. The status is the
 * app's own [JobStatus], never the raw stored string: a row whose status this build cannot name reads
 * [JobStatus.UNKNOWN], which says the result is not known rather than borrowing a word that sounds
 * like one. The words themselves are resources, so the line is in the language on the device.
 */
data class QuickPrintWidgetJob(val printerName: String, val status: JobStatus)

object QuickPrintWidgetJobs {

    /** The newest [limit] jobs from the app's own rows, in the order the history screen shows them. */
    fun recent(jobs: List<PrintJob>, limit: Int = WidgetRefresh.RECENT_JOB_COUNT): List<QuickPrintWidgetJob> =
        jobs.take(limit).map { job ->
            QuickPrintWidgetJob(
                // A row with no name still has to say which printer it was, so the address stands in.
                printerName = job.printerName.ifBlank { job.printerIp },
                status = JobStatus.entries.firstOrNull { it.name.equals(job.status.trim(), ignoreCase = true) }
                    ?: JobStatus.UNKNOWN
            )
        }
}
