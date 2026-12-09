package com.mtolba.printerhubpro.dev

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mtolba.printerhubpro.BuildConfig
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug-only seam that confirms the phone's current network through the same repository call the
 * settings confirm action makes.
 *
 * Why it exists: spec 42.3 refuses a direct print to a private printer on a network the user has not
 * confirmed, and the engine's own decision for the emulator's network is ASK_USER. Gate run 48227347229
 * got the whole plan to the wire and was refused there - `print blocked reason=network_not_confirmed
 * decision=ASK_USER`, NETWORK_NOT_CONFIRMED - so the app was doing what it was told and the scenario
 * had no way to answer the question a person answers on the settings screen.
 *
 * What it is not: a second way to trust a network. It calls PrinterRepository.confirmTrustedNetwork
 * with the id the app itself reports for the network it is on right now: the same call the UI makes,
 * the same store the guard reads, and the same refusals (a public network, or a network that changed
 * between the read and the call, is refused by the repository, not here). It does nothing at all in a
 * release build, and src/debug is not a release source set so it is not compiled into one.
 *
 *   adb shell am broadcast -n com.mtolba.printerhubpro/.dev.ConfirmNetworkReceiver \
 *     -a com.mtolba.printerhubpro.CONFIRM_NETWORK
 */
class ConfirmNetworkReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.DEBUG) {
            Log.w(TAG, "confirm network ignored: this is not a debug build")
            return
        }
        // onReceive runs on the main thread with a deadline: goAsync keeps the process alive until
        // finish(), and the read and the confirm run on this seam's own scope.
        val pending = goAsync()
        val appContext = context.applicationContext
        scope.launch {
            try {
                val repo = PrinterRepository(appContext)
                val trust = repo.getNetworkTrust()
                val decision = "${trust["decision"] ?: ""}"
                val networkId = "${trust["networkId"] ?: ""}"
                if (trust["evaluated"] != true || networkId.isBlank()) {
                    Log.w(TAG, "confirm network: the app cannot read this network (decision=$decision)")
                    return@launch
                }
                val result = repo.confirmTrustedNetwork(networkId)
                if (result["ok"] == true) {
                    Log.i(TAG, "confirm network: confirmed $networkId (decision was $decision)")
                } else {
                    Log.w(
                        TAG,
                        "confirm network: refused $networkId (decision=$decision error=${result["error"]})"
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "confirm network failed: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ConfirmNetwork"

        /** Process-wide, so the work outlives the receiver instance the system created for the broadcast. */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
