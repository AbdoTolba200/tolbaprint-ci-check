package com.mtolba.printerhubpro.printing

import android.content.Context
import android.content.SharedPreferences

/**
 * Row 43.1 (accounting half): the account id and accounting user id a printer usually wants, kept per
 * printer so a job can be prefilled instead of retyped every time.
 *
 * What this store deliberately does NOT hold: the secure-print PIN. Spec 43 keeps the PIN per job in
 * memory only ([SecurePrintStore]), the setup screen tells the user "The app does not save the PIN",
 * and a PIN that outlives the job would be a standing secret on a device that may be shared. Only the
 * two accounting strings live here, and neither of them is a secret.
 *
 * Rules:
 *  - A value is saved only after it passes the same validation the per-job store uses, so a value that
 *    could not be sent is never stored and later prefilled.
 *  - A printer with no entry reads back null, not an empty pair: "nothing saved" and "saved as empty"
 *    must not look the same to the caller.
 *  - Deleting a printer should clear its entry; [clear] is here for that, and a leftover entry is
 *    harmless because the id is the key.
 */
class PrinterAccountingDefaultsCore(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Boolean,
    private val validate: (String, String) -> String? = { accountId, userId ->
        ACCOUNTING_VALIDATOR.validate(accountId, userId)
    }
) {
    data class Defaults(val accountId: String, val accountingUserId: String)

    /** Null when nothing is saved for this printer, or when what is saved cannot be read. */
    fun forPrinter(printerId: String): Defaults? {
        if (printerId.isBlank()) return null
        return Codec.decode(read(key(printerId)))
    }

    /** Returns null on success, or the code that refused it. Saves nothing when the values are refused. */
    fun put(printerId: String, accountId: String, accountingUserId: String): String? {
        if (printerId.isBlank()) return "PRINTER_ID_BLANK"
        validate(accountId, accountingUserId)?.let { return it }
        return if (write(key(printerId), Codec.encode(accountId.trim(), accountingUserId.trim()))) {
            null
        } else {
            "STORE_UNAVAILABLE"
        }
    }

    fun clear(printerId: String): Boolean {
        if (printerId.isBlank()) return false
        return write(key(printerId), null)
    }

    private fun key(printerId: String) = "acct:${printerId.trim()}"

    /**
     * The stored form, kept separate so it can be tested without Android.
     *
     * One line, two halves, newline between them. Validation already forbids control characters, so a
     * newline inside a value cannot reach here and the separator is unambiguous.
     */
    object Codec {
        private const val SEP = '\n'

        fun encode(accountId: String, accountingUserId: String): String = "$accountId$SEP$accountingUserId"

        fun decode(raw: String?): Defaults? {
            if (raw.isNullOrEmpty()) return null
            val at = raw.indexOf(SEP)
            if (at <= 0 || at == raw.length - 1) return null
            val accountId = raw.substring(0, at)
            val accountingUserId = raw.substring(at + 1)
            if (accountId.isBlank() || accountingUserId.isBlank()) return null
            if (accountId.any { it.isISOControl() } || accountingUserId.any { it.isISOControl() }) return null
            return Defaults(accountId, accountingUserId)
        }
    }

}

/** The same rules the per-job store applies, shared so the two can never disagree. */
private val ACCOUNTING_VALIDATOR = JobAccountingStore()

/**
 * Row 43.1: the Android-facing store. SharedPreferences rather than a Room column on purpose: head is
 * already one migration deep, and a printer's accounting defaults are a preference, not part of the
 * printer record, so a backup restores printers without inventing accounting values for them.
 */
object PrinterAccountingDefaults {
    private const val PREFS = "printer_accounting_v1"
    @Volatile private var prefs: SharedPreferences? = null

    fun attach(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    private val core: PrinterAccountingDefaultsCore
        get() {
            val p = prefs
            return PrinterAccountingDefaultsCore(
                read = { key -> p?.getString(key, null) },
                write = { key, value ->
                    if (p == null) {
                        false
                    } else {
                        if (value == null) p.edit().remove(key).apply() else p.edit().putString(key, value).apply()
                        true
                    }
                }
            )
        }

    fun forPrinter(printerId: String): PrinterAccountingDefaultsCore.Defaults? = core.forPrinter(printerId)

    fun put(printerId: String, accountId: String, accountingUserId: String): String? =
        core.put(printerId, accountId, accountingUserId)

    fun clear(printerId: String): Boolean = core.clear(printerId)
}
