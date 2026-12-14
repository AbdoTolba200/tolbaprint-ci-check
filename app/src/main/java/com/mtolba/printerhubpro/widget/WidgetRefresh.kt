package com.mtolba.printerhubpro.widget

import android.content.Context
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

    /** The rows the widget was last painted with. Read here, written only by [recordPaintedJobs]. */
    private var lastPaintedJobs: List<PrintJob> = emptyList()

    fun currentLastPaintedJobs(): List<PrintJob> = lastPaintedJobs

    fun recordPaintedJobs(jobs: List<PrintJob>) {
        lastPaintedJobs = jobs.toList()
    }

    /**
     * Row 51.82: the one call site's worth of work - compare, record, and repaint only when the rows
     * a person can see actually changed.
     *
     * [repaint] is a parameter rather than a direct call so a test can prove the repaint fires when the
     * rows change and stays quiet when they do not; the default is the widget's own refresh. The record
     * is updated before the decision is used, so a list that did not change still becomes the baseline
     * for the next comparison.
     */
    fun refreshIfChanged(
        context: Context,
        currentJobs: List<PrintJob>,
        // A lambda, not QuickPrintWidgetProvider::refreshAll: refreshAll lives in the provider's
        // companion, so the reference is a KFunction2 (companion + Context) and does not satisfy
        // (Context) -> Unit - :app:compileDebugKotlin said exactly that, at this line, in run
        // 49226942177.
        repaint: (Context) -> Unit = { QuickPrintWidgetProvider.refreshAll(it) }
    ): Boolean {
        val changed = shouldRefresh(lastPaintedJobs, currentJobs)
        recordPaintedJobs(currentJobs)
        if (changed) repaint(context)
        return changed
    }
}
