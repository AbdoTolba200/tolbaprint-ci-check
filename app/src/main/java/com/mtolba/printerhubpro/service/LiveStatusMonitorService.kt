package com.mtolba.printerhubpro.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeMapper
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterRepository
import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import com.mtolba.printerhubpro.widget.WidgetRefresh
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LiveStatusMonitorService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    private val repo by lazy { PrinterRepository(applicationContext) }

    private var eventSink: ((Map<String, Any?>) -> Unit)? = null

    /** The job rows the widget was last painted from, so a write that changes nothing visible is skipped. */
    private var lastJobs: List<PrintJob> = emptyList()

    fun setEventSink(sink: ((Map<String, Any?>) -> Unit)?) {
        eventSink = sink
    }

    override fun onBind(intent: Intent?): IBinder {
        return LocalBinder()
    }

    inner class LocalBinder : android.os.Binder() {
        fun getService(): LiveStatusMonitorService = this@LiveStatusMonitorService
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        startForeground(NOTIFICATION_ID, buildNotification(getString(R.string.a60_live_starting)))
        
        if (loopJob?.isActive != true) {
            loopJob = serviceScope.launch {
                // Monitor DB changes and push to UI
                launch {
                    repo.jobs.collectLatest { jobs ->
                        // 50.53: the home-screen widget reads these same rows. Until this call existed nothing
                        // asked it to repaint, so its line went stale until the launcher happened to update it.
                        // The widget is asked only when what it shows changed: a job write that moves nothing a
                        // person can see on the widget is not a reason to repaint it.
                        if (WidgetRefresh.shouldRefresh(lastJobs, jobs)) {
                            lastJobs = jobs
                            QuickPrintWidgetProvider.refreshAll(this@LiveStatusMonitorService)
                        }
                        broadcastEvent(FlutterUiBridgeContract.EVENT_TYPE_JOBS_UPDATE, mapOf("jobs" to jobs.map { FlutterUiBridgeMapper.jobFullSummary(it) }))
                    }
                }
                launch {
                    repo.printers.collectLatest { printers ->
                        // Only send summary to avoid heavy payload
                        // broadcastEvent(FlutterUiBridgeContract.EVENT_TYPE_PRINTERS_UPDATE, mapOf("count" to printers.size))
                    }
                }

                while (isActive) {
                    val snapshot = runCatching { repo.performLiveMonitoringCycle() }.getOrElse { error ->
                        repo.reconcileLiveJobs()
                        PrinterRepository.LiveMonitoringCycleSnapshot(
                            printersChecked = 0,
                            jobsUpdated = 0,
                            nextDelayMs = 15_000L,
                            summary = error.message ?: getString(R.string.a60_live_update_failed)
                        )
                    }
                    updateNotification(snapshot.summary)
                    
                    broadcastEvent(FlutterUiBridgeContract.EVENT_TYPE_MONITORING_SNAPSHOT, mapOf(
                        "printersChecked" to snapshot.printersChecked,
                        "jobsUpdated" to snapshot.jobsUpdated,
                        "summary" to snapshot.summary
                    ))

                    delay(snapshot.nextDelayMs)
                }
            }
        }
        return START_STICKY
    }

    private fun broadcastEvent(type: String, data: Map<String, Any?>) {
        eventSink?.invoke(mapOf("type" to type, "data" to data))
    }

    override fun onDestroy() {
        loopJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.a60_live_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.tolbaprint_icon)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.a60_live_channel_name), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "tolbaprint_live_monitor"
        private const val NOTIFICATION_ID = 2205
    }
}
