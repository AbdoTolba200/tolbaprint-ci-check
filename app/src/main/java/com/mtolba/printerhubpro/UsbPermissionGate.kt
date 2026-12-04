package com.mtolba.printerhubpro

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** The outcome of asking for USB access to one printer. A value, never a toast. */
sealed class UsbPermissionResult {
    /** Access was already held; no dialog was shown. */
    object AlreadyGranted : UsbPermissionResult()
    /** The user allowed access in the system dialog. */
    object Granted : UsbPermissionResult()
    /** The user refused in the system dialog. */
    data class Denied(val printerName: String) : UsbPermissionResult()
    /** The request could not be made: [code] is one of the UsbPermissionGate.CODE_* values. */
    data class Unavailable(val code: String, val printerName: String) : UsbPermissionResult()

    val isReady: Boolean get() = this is AlreadyGranted || this is Granted

    /** The code a caller raises for a failure, null when ready. "USB_PERMISSION_DENIED" is the denial code. */
    val errorCode: String? get() = when (this) {
        is AlreadyGranted, is Granted -> null
        is Denied -> UsbPermissionGate.CODE_DENIED
        is Unavailable -> code
    }
}

/**
 * Spec 3 (USB printing): asks the system for access to a USB printer and reports the answer. One copy of the
 * request and the receiver, used by MainActivity and by the Flutter bridge.
 *
 * - [ensure] is a suspend function and may be called from any thread (the bridge handlers run on Dispatchers.IO).
 *   It hops to the main thread itself for requestPermission. It shows no toast and no UI of its own.
 * - Call [register] once in onCreate and [unregister] in onDestroy. Pending asks are answered Unavailable(CANCELED)
 *   on unregister, so no caller waits forever.
 * - No USB_DEVICE_ATTACHED filter exists or is added: nothing launches the app when a printer is plugged in.
 */
class UsbPermissionGate(private val activity: Activity) {

    private class Pending(val printerName: String, val resume: (UsbPermissionResult) -> Unit)

    private val pending = ConcurrentHashMap<Int, MutableList<Pending>>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION) return
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            val waiting = if (device != null) pending.remove(device.deviceId).orEmpty() else drainAll()
            waiting.forEach { w ->
                w.resume(if (granted) UsbPermissionResult.Granted else UsbPermissionResult.Denied(w.printerName))
            }
        }
    }

    private fun drainAll(): List<Pending> {
        val all = pending.values.flatten()
        pending.clear()
        return all
    }

    fun register() {
        val filter = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION") activity.registerReceiver(receiver, filter)
        }
    }

    fun unregister() {
        runCatching { activity.unregisterReceiver(receiver) }
        drainAll().forEach { it.resume(UsbPermissionResult.Unavailable(CODE_CANCELED, it.printerName)) }
    }

    /** Asks for access to [printer]. Call only for a USB printer. Resumes exactly once. */
    suspend fun ensure(printer: PrinterDevice): UsbPermissionResult = suspendCancellableCoroutine { cont ->
        val name = printer.customName.ifBlank { printer.name }
        activity.runOnUiThread {
            val target = extractUsbTarget(printer)
            val manager = activity.getSystemService(Context.USB_SERVICE) as? UsbManager
            val device = if (target != null && manager != null) {
                manager.deviceList.values.firstOrNull {
                    (target.deviceId != null && it.deviceId == target.deviceId) ||
                        (it.vendorId == target.vendorId && it.productId == target.productId)
                }
            } else null
            val early = preCheck(
                hasTarget = target != null,
                hasHost = manager != null,
                deviceConnected = device != null,
                alreadyGranted = device != null && manager != null && manager.hasPermission(device),
                printerName = name
            )
            if (early != null) {
                if (cont.isActive) cont.resume(early)
                return@runOnUiThread
            }
            val usbDevice = device ?: return@runOnUiThread
            pending.getOrPut(usbDevice.deviceId) { java.util.Collections.synchronizedList(mutableListOf()) }
                .add(Pending(name) { if (cont.isActive) cont.resume(it) })
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val permissionIntent = PendingIntent.getBroadcast(
                activity, usbDevice.deviceId, Intent(ACTION).setPackage(activity.packageName), flags
            )
            manager?.requestPermission(usbDevice, permissionIntent)
        }
    }

    /**
     * Asks for every USB printer in [printers], one after another, and stops at the first that is not ready.
     * Returns AlreadyGranted when the list holds no USB printer at all.
     */
    suspend fun ensureAll(printers: List<PrinterDevice>): UsbPermissionResult {
        var last: UsbPermissionResult = UsbPermissionResult.AlreadyGranted
        for (printer in printers.filter { it.isUsbPrinter() }) {
            last = ensure(printer)
            if (!last.isReady) return last
        }
        return last
    }

    companion object {
        const val ACTION = "com.mtolba.printerhubpro.USB_PERMISSION"
        const val CODE_DENIED = "USB_PERMISSION_DENIED"
        const val CODE_NO_TARGET = "USB_NO_TARGET"
        const val CODE_HOST_UNAVAILABLE = "USB_HOST_UNAVAILABLE"
        const val CODE_NOT_CONNECTED = "USB_NOT_CONNECTED"
        const val CODE_CANCELED = "USB_REQUEST_CANCELED"

        /** Pure: what can be decided before any dialog. null means a request is needed. */
        fun preCheck(hasTarget: Boolean, hasHost: Boolean, deviceConnected: Boolean, alreadyGranted: Boolean, printerName: String): UsbPermissionResult? = when {
            !hasTarget -> UsbPermissionResult.Unavailable(CODE_NO_TARGET, printerName)
            !hasHost -> UsbPermissionResult.Unavailable(CODE_HOST_UNAVAILABLE, printerName)
            !deviceConnected -> UsbPermissionResult.Unavailable(CODE_NOT_CONNECTED, printerName)
            alreadyGranted -> UsbPermissionResult.AlreadyGranted
            else -> null
        }
    }
}
