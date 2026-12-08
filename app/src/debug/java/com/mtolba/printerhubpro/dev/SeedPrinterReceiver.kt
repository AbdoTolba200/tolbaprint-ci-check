package com.mtolba.printerhubpro.dev

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mtolba.printerhubpro.BuildConfig
import com.mtolba.printerhubpro.model.ManualProtocolChoice
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.runBlocking

/**
 * Debug-only seam that creates a printer through the same repository call the Manual add form makes.
 *
 * Why it exists: the printer-sim job scenario has to prove the job reaching the device, and three
 * runs in a row died inside the form before the send. Main, 20:01: seed the printer through the
 * app's own add path without the UI, from a test-only entry point calling the same repository and
 * store the form calls, so the printer exists exactly as it would if it had been typed in.
 *
 * What it is not: a second way to add a printer. It calls PrinterRepository.saveDiscoveredPrinter and
 * adoptDefaultIfNone - the same two calls FlutterFrontendActivity's saveManualPrinter branch makes,
 * with the same ManualProtocolChoice mapping - and it does nothing at all in a release build. The
 * add form keeps its own coverage in the journey scenario; this only stops form automation from
 * standing between the job and the device.
 *
 *   adb shell am broadcast -a com.mtolba.printerhubpro.SEED_PRINTER \
 *     --es host 10.0.2.2 --ei port 631 --es protocol IPP --es name "Runner printer"
 */
class SeedPrinterReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.DEBUG) {
            Log.w(TAG, "seed printer ignored: this is not a debug build")
            return
        }
        val host = intent.getStringExtra(EXTRA_HOST)?.trim().orEmpty()
        if (host.isEmpty()) {
            Log.w(TAG, "seed printer ignored: no host extra")
            return
        }
        val name = intent.getStringExtra(EXTRA_NAME)?.trim().orEmpty().ifEmpty { host }
        val port = intent.getIntExtra(EXTRA_PORT, 0)
        val protocol = intent.getStringExtra(EXTRA_PROTOCOL)?.trim().orEmpty()
        val notes = intent.getStringExtra(EXTRA_NOTES).orEmpty()
        val pending = goAsync()
        Thread {
            try {
                runBlocking {
                    val repo = PrinterRepository(context.applicationContext)
                    val choice = ManualProtocolChoice.fromInput(protocol)
                    val printer = PrinterDevice(
                        name = name,
                        ip = host,
                        notes = notes,
                        connectionType = "يدوي",
                        endpointHost = host,
                        endpointPort = port.coerceAtLeast(0).takeIf { it > 0 } ?: choice.endpointPort,
                        defaultProtocol = choice.defaultProtocol,
                        endpointProtocolGuess = choice.endpointProtocolGuess
                    )
                    repo.saveDiscoveredPrinter(printer)
                    val saved = repo.printers.first().firstOrNull { it.ip == host }
                    if (saved == null) {
                        Log.w(TAG, "seed printer: save returned but no printer holds $host")
                    } else {
                        repo.adoptDefaultIfNone(listOf(saved.id))
                        Log.i(TAG, "seed printer: saved ${saved.id} \"$name\" $host:$port $protocol")
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "seed printer failed: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        private const val TAG = "SeedPrinter"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_PROTOCOL = "protocol"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_NOTES = "notes"
    }
}
