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
import androidx.core.text.BidiFormatter
import com.mtolba.printerhubpro.R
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
                context.getString(R.string.a60_notif_channel_jobs_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = context.getString(R.string.a60_notif_channel_jobs_desc) }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PRINTER_ALERTS,
                context.getString(R.string.a60_notif_channel_alerts_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = context.getString(R.string.a60_notif_channel_alerts_desc) }
        )
    }

    fun notifyJobTransition(context: Context, current: PrintJob) {
        if (!context.hasPostNotificationsPermission()) return
        // Names (document, printer, failure reason) can be Latin inside Arabic text; the bidi
        // isolates keep punctuation and order intact. Placeholders are positional.
        val doc = context.bidi(current.documentName)
        val printer = context.bidi(current.printerName)
        val (title, body, alertChannel) = when (current.lifecycleState) {
            // 21.2 "Print Job Accepted": the job was handed over and taken. The text says accepted, not printed.
            "SUBMITTED" -> Triple(
                context.getString(R.string.a60_notif_job_accepted_title),
                context.getString(R.string.a60_notif_job_accepted_body, doc),
                false
            )
            "PRINTING" -> Triple(
                context.getString(R.string.a60_notif_job_started_title),
                context.getString(R.string.a60_notif_job_started_body, doc, printer),
                false
            )
            "COMPLETED", "SUCCESS" -> {
                val confirmed = current.statusSource.equals("PRINTER", true) && !current.truthfulEstimate
                Triple(
                    context.getString(
                        if (confirmed) R.string.a60_notif_job_done_confirmed_title else R.string.a60_notif_job_accepted_title
                    ),
                    if (confirmed) {
                        context.getString(R.string.a60_notif_job_done_confirmed_body, doc, printer)
                    } else {
                        context.getString(R.string.a60_notif_job_accepted_body, doc)
                    },
                    confirmed
                )
            }
            "FAILED" -> Triple(
                context.getString(R.string.a60_notif_job_failed_title),
                context.getString(
                    R.string.a60_notif_job_failed_body,
                    doc,
                    printer,
                    context.bidi(current.message.ifBlank { context.getString(R.string.a60_unknown_reason) })
                ),
                true
            )
            "CANCELED" -> Triple(
                context.getString(R.string.a60_notif_job_canceled_title),
                context.getString(R.string.a60_notif_job_canceled_body, doc, printer),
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
        val name = context.bidi(printerName)
        val (title, body) = when (kind) {
            PrinterAlertKind.PRINTER_OFFLINE ->
                context.getString(R.string.a60_alert_offline_title) to
                    context.getString(R.string.a60_alert_offline_body, name)
            PrinterAlertKind.PAPER_OUT ->
                context.getString(R.string.a60_alert_paper_out_title) to
                    context.getString(R.string.a60_alert_paper_out_body, name)
            PrinterAlertKind.TONER_LOW ->
                context.getString(R.string.a60_alert_toner_low_title) to
                    context.getString(R.string.a60_alert_toner_low_body, name)
            PrinterAlertKind.ERROR_RAISED ->
                context.getString(R.string.a60_alert_error_title) to
                    context.getString(R.string.a60_alert_error_body, name)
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

    /** Wraps arbitrary text (printer/document names) in bidi isolates for use inside Arabic sentences. */
    private fun Context.bidi(text: String): String = BidiFormatter.getInstance(true).unicodeWrap(text)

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
