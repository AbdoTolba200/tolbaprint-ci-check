package com.mtolba.printerhubpro.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.mtolba.printerhubpro.printing.PrintJobQueue
import com.mtolba.printerhubpro.repo.PrintJobQueueHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The prefs-backed record store. commit(), not apply(): a hold is taken only after the record is on disk. */
class PrefsArrivalHoldStore(private val app: Context) : ArrivalHoldStore {
    override fun read(): String? = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)

    override fun write(text: String): Boolean =
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, text).commit()

    private companion object {
        const val PREFS = "arrival_holds"
        const val KEY = "held"
    }
}

/** The process-wide print queue, seen through the exact-reason operations the registry uses. */
class QueueArrivalHoldAdapter(private val queue: PrintJobQueue) : ArrivalHoldQueue {
    override fun hold(jobId: String, reason: String) = queue.holdJob(jobId, reason)
    override fun isHeldFor(jobId: String, reason: String) = queue.isJobHeldFor(jobId, reason)
    override fun releaseHeldFor(jobId: String, reason: String) = queue.releaseJobHeldFor(jobId, reason)
    override fun replaceReason(jobId: String, expected: String, newReason: String) =
        queue.replaceHoldReason(jobId, expected, newReason)
    override fun cancel(jobId: String) = queue.cancel(jobId)
}

/**
 * Reads the connected Wi-Fi name. Android returns it only with the location permission granted AND
 * location services on; otherwise it hands back a placeholder. That case is [SsidReading.Unreadable],
 * never a name, so a hold that cannot read the network never matches and expires at its deadline.
 */
class WifiSsidReader(private val app: Context) : ArrivalSsidReader {
    override fun read(): SsidReading {
        val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return SsidReading.Unreadable("LOCATION_PERMISSION_DENIED")
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null || !LocationManagerCompat.isLocationEnabled(lm)) {
            return SsidReading.Unreadable("LOCATION_SERVICES_OFF")
        }
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return SsidReading.Unreadable("NO_WIFI_SERVICE")
        @Suppress("DEPRECATION")
        val info = runCatching { wifi.connectionInfo }.getOrNull()
            ?: return SsidReading.Unreadable("WIFI_INFO_UNAVAILABLE")
        if (info.networkId == -1) return SsidReading.NoNetwork
        val raw = info.ssid.orEmpty()
        val name = raw.removeSurrounding("\"")
        if (name.isBlank() || raw == "<unknown ssid>") return SsidReading.Unreadable("SSID_HIDDEN")
        return SsidReading.Name(name)
    }
}

/** The one registry of the process, and the ticker that runs only while a hold is live. */
object ArrivalHolds {
    private const val TICK_MS = 15_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ticker: Job? = null

    @Volatile private var instance: ArrivalHoldRegistry? = null

    fun get(context: Context): ArrivalHoldRegistry {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val app = context.applicationContext
            val registry = ArrivalHoldRegistry(
                store = PrefsArrivalHoldStore(app),
                queue = QueueArrivalHoldAdapter(PrintJobQueueHolder.queue),
                ssid = WifiSsidReader(app),
                onLiveChanged = { live -> setTicker(live) },
            )
            instance = registry
            return registry
        }
    }

    private fun setTicker(live: Boolean) {
        synchronized(this) {
            if (live) {
                if (ticker?.isActive != true) {
                    ticker = scope.launch {
                        while (isActive) {
                            delay(TICK_MS)
                            instance?.tick()
                        }
                    }
                }
            } else {
                ticker?.cancel()
                ticker = null
            }
        }
    }
}
