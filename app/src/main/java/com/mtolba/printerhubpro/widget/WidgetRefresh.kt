package com.mtolba.printerhubpro.widget

import com.mtolba.printerhubpro.model.PrintJob

/**
 * Row 50.53: when the home-screen widget's picture of the last jobs can have changed.
 *
 * The widget shows the default printer's state and, from this patch on, the last three jobs - each
 * job's printer and what happened to it. Both come from the app's own rows, so the only question here
 * is whether a new list of rows says something different from the one the widget was last painted
 * with. That is a comparison, not a guess: the newest three jobs' id, printer name and status are the
 * whole of what the widget can show, and a progress tick it does not show is not a reason to repaint.
 *
 * [com.mtolba.printerhubpro.service.LiveStatusMonitorService] already collects every job write, and
 * asks this before asking the widget to repaint. Written, not compiled, not run: this lane has no
 * Android SDK. The JVM test beside it covers the comparison itself.
 */
object WidgetRefresh {

    /** How many jobs the widget shows. One number, so the line and this comparison cannot disagree. */
    const val RECENT_JOB_COUNT = 3

    /** The part of one job the widget can show. */
    fun visibleRow(job: PrintJob): String =
        job.id + "\u0001" + job.printerName + "\u0001" + job.status

    /** What the widget can show about the newest [limit] jobs, in the order it shows them. */
    fun signature(jobs: List<PrintJob>, limit: Int = RECENT_JOB_COUNT): List<String> =
        jobs.take(limit).map { visibleRow(it) }

    /**
     * True when repainting can change something a person sees.
     *
     * A first list after an empty one is true on purpose: a widget can be placed while the app is not
     * running, so its last paint may be older than these rows.
     */
    fun shouldRefresh(previous: List<PrintJob>, next: List<PrintJob>): Boolean =
        signature(previous) != signature(next)
}
