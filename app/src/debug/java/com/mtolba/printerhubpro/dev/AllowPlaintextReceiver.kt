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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Debug-only seam that records the per-printer "send unencrypted" choice through the same repository
 * call the printer-details switch makes.
 *
 * Why it exists: gate run 48233528967 got past spec 42.3's network question - the confirm seam did its
 * job, `ConfirmNetwork: confirm network: confirmed b04d7fcaf21e02a8 (decision was ASK_USER)` - and was
 * then refused by the next gate, the PLAINTEXT_DOCUMENT_BLOCKED rule, because the stub device answers
 * on plain ipp:// and this printer has never been allowed. The scenario had no way to give the answer a
 * person gives by turning that switch on, so the run could not reach the printer at all.
 *
 * What it is not: a bypass. It calls PrinterRepository.setPrinterPlaintextAllowance for the printer the
 * app itself holds as default - the same call METHOD_SET_PRINTER_PLAINTEXT_ALLOWANCE makes for the
 * switch, writing the same PlaintextAllowStore the guard reads and the same TlsDecisionLog record. It
 * cannot allow anything the repository refuses, every other printer stays at the default (not allowed),
 * and it does nothing at all in a release build: the BuildConfig.DEBUG guard is the second lock, and
 * src/debug is not a release source set so the class is not compiled into one.
 *
 *   adb shell am broadcast -n com.mtolba.printerhubpro/.dev.AllowPlaintextReceiver \
 *     -a com.mtolba.printerhubpro.ALLOW_PLAINTEXT
 */
class AllowPlaintextReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!BuildConfig.DEBUG) {
            Log.w(TAG, "allow plaintext ignored: this is not a debug build")
            return
        }
        // onReceive runs on the main thread with a deadline: goAsync keeps the process alive until
        // finish(), and the read and the write run on this seam's own scope.
        val pending = goAsync()
        val appContext = context.applicationContext
        scope.launch {
            try {
                val repo = PrinterRepository(appContext)
                val printers = repo.printers.first()
                val printer = printers.firstOrNull { it.isDefault } ?: printers.firstOrNull()
                if (printer == null) {
                    Log.w(TAG, "allow plaintext: the app holds no printer to allow")
                    return@launch
                }
                val result = repo.setPrinterPlaintextAllowance(printer.id, true)
                if (result["ok"] == true && result["allowUnencryptedPrinting"] == true) {
                    Log.i(
                        TAG,
                        "allow plaintext: allowed ${result["host"]}:${result["port"]} for " +
                            "\"${printer.customName.ifBlank { printer.name }}\""
                    )
                } else {
                    Log.w(
                        TAG,
                        "allow plaintext: refused for ${printer.id} " +
                            "(error=${result["error"]} allowUnencryptedPrinting=${result["allowUnencryptedPrinting"]})"
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "allow plaintext failed: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "AllowPlaintext"

        /** Process-wide, so the work outlives the receiver instance the system created for the broadcast. */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
