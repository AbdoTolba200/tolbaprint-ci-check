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

class QuickPrintWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { appWidgetId ->
            val intent = Intent(context, FlutterFrontendActivity::class.java).apply {
                action = ACTION_QUICK_PRINT
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val views = RemoteViews(context.packageName, R.layout.widget_quick_print).apply {
                setOnClickPendingIntent(R.id.widget_quick_print_button, pendingIntent)
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    companion object {
        const val ACTION_QUICK_PRINT = "com.mtolba.printerhubpro.action.QUICK_PRINT"

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickPrintWidgetProvider::class.java))
            if (ids.isNotEmpty()) QuickPrintWidgetProvider().onUpdate(context, manager, ids)
        }
    }
}
