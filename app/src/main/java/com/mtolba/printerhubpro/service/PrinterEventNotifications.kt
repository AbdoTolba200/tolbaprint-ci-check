package com.mtolba.printerhubpro.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.repo.PrinterAlertKind

/**
 * Event notifications for job lifecycle transitions confirmed by the reconcile loop.
 * Truthful by design: a "completed" notification is only sent when the state source
 * is a direct printer report (statusSource == PRINTER, truthfulEstimate == false);
 * otherwise the notification text says the outcome is only transport-accepted.
 */
object PrinterEventNotifications {
    private const val CHANNEL_JOB_EVENTS = "tolbaprint_job_events"
    private const val CHANNEL_PRINTER_ALERTS = "tolbaprint_printer_alerts"
    private const val JOB_NOTIFICATION_ID_BASE = 40_000
    private const val PRINTER_ALERT_NOTIFICATION_ID_BASE = 50_000

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_JOB_EVENTS,
                "نتائج مهام الطباعة",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "إشعارات عند بدء الطباعة أو اكتمالها أو فشلها" }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PRINTER_ALERTS,
                "تنبيهات الطابعة",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "تنبيهات حالة الطابعة العاجلة" }
        )
    }

    fun notifyJobTransition(context: Context, current: PrintJob) {
        if (!context.hasPostNotificationsPermission()) return
        val (title, body, alertChannel) = when (current.lifecycleState) {
            "PRINTING" -> Triple(
                "بدأت الطباعة",
                "«${current.documentName}» قيد التنفيذ على ${current.printerName}.",
                false
            )
            "COMPLETED", "SUCCESS" -> {
                val confirmed = current.statusSource.equals("PRINTER", true) && !current.truthfulEstimate
                Triple(
                    if (confirmed) "اكتملت الطباعة (مؤكدة من الطابعة)" else "تم قبول المهمة",
                    if (confirmed) {
                        "«${current.documentName}» اكتملت على ${current.printerName}."
                    } else {
                        "«${current.documentName}» قُبلت؛ لم يتم تأكيد الاكتمال من الطابعة بعد."
                    },
                    confirmed
                )
            }
            "FAILED" -> Triple(
                "فشلت المهمة",
                "«${current.documentName}» على ${current.printerName}: ${current.message.ifBlank { "سبب غير معروف" }}",
                true
            )
            "CANCELED" -> Triple(
                "أُلغيت المهمة",
                "«${current.documentName}» على ${current.printerName}.",
                false
            )
            else -> return
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(
            context,
            if (alertChannel) CHANNEL_PRINTER_ALERTS else CHANNEL_JOB_EVENTS
        )
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        val id = JOB_NOTIFICATION_ID_BASE + (current.id.hashCode() and 0xFFFF)
        runCatching { manager.notify(id, notification) }
    }

    /**
     * I-6 (spec §21): printer-alert notifications for monitor-cycle state
     * transitions (offline / paper-out / toner-low). Callers raise these only on a
     * false→true truth transition with the per-event gate AND the master switch on
     * (see PrinterAlertTransitions) — this method is the posting layer only.
     */
    fun notifyPrinterAlert(context: Context, kind: PrinterAlertKind, printerName: String) {
        if (!context.hasPostNotificationsPermission()) return
        val (title, body) = when (kind) {
            PrinterAlertKind.PRINTER_OFFLINE ->
                "الطابعة غير متصلة" to
                    "الطابعة غير متصلة: $printerName. تحقق من الطاقة والاتصال بالشبكة."
            PrinterAlertKind.PAPER_OUT ->
                "نفد الورق" to
                    "نفد الورق في الطابعة «$printerName». أعد تحميل الورق للمتابعة."
            PrinterAlertKind.TONER_LOW ->
                "الحبر منخفض" to
                    "مستوى الحبر (التونر) منخفض في الطابعة «$printerName». جهّز بديلاً."
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(context, CHANNEL_PRINTER_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        val id = PRINTER_ALERT_NOTIFICATION_ID_BASE + (kind.name.hashCode() and 0xFFFF)
        runCatching { manager.notify(id, notification) }
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent()
        return PendingIntent.getActivity(
            context,
            0,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun Context.hasPostNotificationsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
}
