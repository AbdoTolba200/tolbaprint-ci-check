package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Refreshes what the printer itself reports through the native capability query and stores the firmware version
 * the reply carries (PrinterRepository.applyCapabilityQueryReply). Written, not compiled, not run.
 *
 * nativeQueryCapabilities (native/printer_core lib.rs) reads four string keys: "ip", "hostname", "model", "vendor";
 * a missing or blank one is read as "". We send only the first three: "vendor" is never sent, because the only
 * vendor the app holds (brandHint) can be a text-matched guess, not a reported manufacturer.
 */
object CapabilityRefresh {
    /**
     * ip = the saved address, hostname = hostName, model = modelHint (only the model the device itself reported,
     * never modelHintInferred). No vendor. Blank values are left out, which the native side reads as "".
     */
    fun printerJson(p: PrinterDevice): String = JSONObject().apply {
        put("ip", p.ip.trim())
        p.hostName.trim().takeIf { it.isNotEmpty() }?.let { put("hostname", it) }
        p.modelHint.trim().takeIf { it.isNotEmpty() }?.let { put("model", it) }
    }.toString()

    data class Outcome(
        /** The reply said ok:true. False for an error reply, an unreadable reply or a printer that is not saved. */
        val replyOk: Boolean,
        /** The firmware version now stored for the printer (possibly from before), or null when none was ever reported. */
        val storedFirmwareVersion: String?,
        /** The reply's own error text when it had one. */
        val error: String?
    )

    /** Pure core: [query] is RustNetBridge.queryCapabilities, [apply] is PrinterRepository.applyCapabilityQueryReply. */
    suspend fun refresh(
        printer: PrinterDevice,
        query: (String) -> String,
        apply: suspend (String, String) -> String?
    ): Outcome {
        val reply = withContext(Dispatchers.IO) { query(printerJson(printer)) }
        val obj = runCatching { JSONObject(reply) }.getOrNull()
        val stored = apply(printer.id, reply)
        return Outcome(
            replyOk = obj?.optBoolean("ok", false) == true,
            storedFirmwareVersion = stored,
            error = obj?.takeIf { it.has("error") && !it.isNull("error") }?.optString("error")?.takeIf { it.isNotBlank() }
        )
    }

    /** The one call for the app: look the printer up, query it, store the firmware version. Null when the printer is not saved. */
    suspend fun refresh(repo: PrinterRepository, printerId: String): Outcome? {
        val printer = repo.getPrinter(printerId) ?: return null
        return refresh(printer, RustNetBridge::queryCapabilities, repo::applyCapabilityQueryReply)
    }
}
