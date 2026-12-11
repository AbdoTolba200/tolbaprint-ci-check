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
                val state = try {
                    QuickPrintWidget.stateFor(AppDatabase.get(appContext).printerDao().getAllOnce())
                } catch (e: Exception) {
                    QuickPrintWidget.unreadable()
                }
                withContext(Dispatchers.Main) {
                    appWidgetIds.forEach { appWidgetId -> paint(appContext, appWidgetManager, appWidgetId, state) }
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
        state: QuickPrintWidgetState
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_quick_print).apply {
            setOnClickPendingIntent(R.id.widget_quick_print_button, quickPrintIntent(context, appWidgetId))
            setTextViewText(
                R.id.widget_quick_print_state,
                // 50.53: when the printer told us why, the line says why - the condition, not the reason's name.
                // The widget sits on the home screen, so this is the surface where a sentence in the wrong
                // language is most visible; every string below exists in values/, values-ar/ and values-en/.
                state.text(context.getString(conditionStringRes(state.condition) ?: factStringRes(state.reason)))
            )
        }
        appWidgetManager.updateAppWidget(appWidgetId, views)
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
