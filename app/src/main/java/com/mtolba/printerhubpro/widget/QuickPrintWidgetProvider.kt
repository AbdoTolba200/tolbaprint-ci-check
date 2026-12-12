package com.mtolba.printerhubpro.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.mtolba.printerhubpro.FlutterFrontendActivity
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.tile.conditionStringRes
import com.mtolba.printerhubpro.tile.QuickPrintTileReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Row 50.53: the home-screen Quick Print widget.
 *
 * It is a button and a line of state. The line says which printer Quick Print will use and what is
 * true about it, read from the app's own printer rows ([AppDatabase]) exactly as the Quick Settings
 * tile reads them, so the widget and the tile cannot disagree. [refreshAll] re-reads those rows, so a
 * change made in the app reaches the widget instead of repainting the view it already had.
 *
 * The decision is [QuickPrintWidget]'s; this class only paints it and turns the reason into words. A
 * store that cannot be read is said out loud, never shown as "no printers". Needs a device to verify:
 * add the widget from the launcher's widget picker.
 */
class QuickPrintWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        // The printer rows are a database read: it happens off the main thread, and the broadcast is
        // kept alive until the widget has been painted.
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val db = AppDatabase.get(appContext)
                val state = try {
                    QuickPrintWidget.stateFor(db.printerDao().getAllOnce())
                } catch (e: Exception) {
                    QuickPrintWidget.unreadable()
                }
                // 50.53: the last jobs come from the same table the history screen reads - printJobDao is
                // PrinterRepository.jobs, ordered newest first - so the widget cannot show a job the app does
                // not have. A store that cannot be read says so; it is never shown as "no jobs".
                val recentJobs: List<QuickPrintWidgetJob>? = try {
                    QuickPrintWidgetJobs.recent(db.printJobDao().getAllOnce())
                } catch (e: Exception) {
                    null
                }
                withContext(Dispatchers.Main) {
                    appWidgetIds.forEach { appWidgetId ->
                        paint(appContext, appWidgetManager, appWidgetId, state, recentJobs)
                    }
                }
            } finally {
                pending?.finish()
            }
        }
    }

    private fun paint(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        state: QuickPrintWidgetState,
        recentJobs: List<QuickPrintWidgetJob>?
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, widgetViews(context, appWidgetId, state, recentJobs))
    }

    /**
     * Row 51.51.f1: the views the widget is painted with, split out of [paint] so a test can read what reaches the
     * home screen instead of reading the state object it came from. Nothing about the painting changes; the only
     * difference is that the RemoteViews can be built without an AppWidgetManager.
     */
    internal fun widgetViews(
        context: Context,
        appWidgetId: Int,
        state: QuickPrintWidgetState,
        recentJobs: List<QuickPrintWidgetJob>?
    ): RemoteViews {
        return RemoteViews(context.packageName, R.layout.widget_quick_print).apply {
            setOnClickPendingIntent(R.id.widget_quick_print_button, quickPrintIntent(context, appWidgetId))
            // 50.53: the third thing the row asks for - the last three jobs, each with the printer it went to
            // and what happened. Null is "the store could not be read", which is not the same as "no jobs".
            setTextViewText(R.id.widget_quick_print_jobs, jobsLine(context, recentJobs))
            setTextViewText(
                R.id.widget_quick_print_state,
                // 50.53: when the printer told us why, the line says why - the condition, not the reason's name.
                // The widget sits on the home screen, so this is the surface where a sentence in the wrong
                // language is most visible; every string below exists in values/, values-ar/ and values-en/.
                state.text(context.getString(conditionStringRes(state.condition) ?: factStringRes(state.reason)))
            )
        }
    }

    private fun quickPrintIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, FlutterFrontendActivity::class.java).apply {
            action = ACTION_QUICK_PRINT
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * The last jobs as one string, one line per job: the printer, then what happened to it.
     *
     * Null is a store that could not be read, and it says so; an empty list is a person who has not
     * printed anything yet, and it says that instead. Neither is a blank line, which would read as
     * "there is nothing to say" in both cases.
     */
    private fun jobsLine(context: Context, jobs: List<QuickPrintWidgetJob>?): String = when {
        jobs == null -> context.getString(R.string.widget_jobs_unreadable)
        jobs.isEmpty() -> context.getString(R.string.widget_no_recent_jobs)
        else -> jobs.joinToString("\n") { job ->
            context.getString(
                R.string.widget_job_line,
                job.printerName,
                context.getString(jobStatusStringRes(job.status))
            )
        }
    }

    /**
     * The word for a job's state. Exhaustive on purpose: a new [JobStatus] does not compile until
     * someone decides what the widget says about it, and no state borrows another state's word -
     * COMPLETED is not "success" and UNKNOWN is not a result.
     */
    private fun jobStatusStringRes(status: JobStatus): Int = when (status) {
        JobStatus.QUEUED -> R.string.job_status_queued
        JobStatus.SUBMITTED -> R.string.job_status_submitted
        JobStatus.SPOOLING -> R.string.job_status_spooling
        JobStatus.PRINTING -> R.string.job_status_printing
        JobStatus.COMPLETED -> R.string.job_status_completed
        JobStatus.SUCCESS -> R.string.job_status_success
        JobStatus.FAILED -> R.string.job_status_failed
        JobStatus.CANCELED -> R.string.job_status_canceled
        JobStatus.UNKNOWN -> R.string.job_status_unknown
        JobStatus.PENDING -> R.string.job_status_pending
    }

    /**
     * The widget's words for the one fact it reports. The same strings the tile uses, so the two
     * surfaces cannot word the same state differently.
     */
    private fun factStringRes(reason: QuickPrintTileReason): Int = when (reason) {
        QuickPrintTileReason.ONLINE -> R.string.tile_state_online
        QuickPrintTileReason.BUSY -> R.string.tile_state_busy
        QuickPrintTileReason.DEGRADED -> R.string.tile_state_degraded
        QuickPrintTileReason.OFFLINE -> R.string.tile_state_offline
        QuickPrintTileReason.STATE_NOT_REPORTED -> R.string.tile_state_not_reported
        QuickPrintTileReason.STATE_UNSUPPORTED -> R.string.tile_state_unsupported
        QuickPrintTileReason.STATE_UNKNOWN -> R.string.tile_state_unknown
        QuickPrintTileReason.NO_DEFAULT_PRINTER -> R.string.tile_no_default_printer
        QuickPrintTileReason.NO_PRINTERS -> R.string.tile_no_printers
        QuickPrintTileReason.STATE_UNREADABLE -> R.string.tile_state_unreadable
        // The condition names the fact, so the reason itself has no words of its own; the branch exists because
        // this `when` is exhaustive on purpose - a new reason must be given words here, not silently defaulted.
        QuickPrintTileReason.NEEDS_ATTENTION -> R.string.tile_condition_error
    }

    companion object {
        const val ACTION_QUICK_PRINT = "com.mtolba.printerhubpro.action.QUICK_PRINT"

        /** Ask every placed widget to re-read printer state and repaint. */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickPrintWidgetProvider::class.java))
            if (ids.isEmpty()) return
            context.sendBroadcast(Intent(context, QuickPrintWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            })
        }
    }
}
