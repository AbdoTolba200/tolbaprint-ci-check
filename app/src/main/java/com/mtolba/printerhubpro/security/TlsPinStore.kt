package com.mtolba.printerhubpro.security

import android.content.Context
import android.content.SharedPreferences
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.util.Locale

/**
 * Phase 4o (spec 22/42): persists the SHA-256 certificate pin a user explicitly
 * trusted for a printer's host:port, and hands it to the Rust engine before IPP
 * calls. Trust is only ever recorded by an explicit user action
 * ([trust]); a changed certificate is reported, never silently re-pinned.
 */
object TlsPinStore {
    private const val PREFS = "tls_pins_v1"
    @Volatile private var prefs: SharedPreferences? = null

    fun attach(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /**
     * PINNED_NOT_SEEN: a pin is stored but no handshake has been observed yet, so
     * there is no evidence of a match. The UI must not show "match" for it.
     */
    enum class State { NO_CERT_SEEN, NOT_PINNED, PINNED_NOT_SEEN, PINNED_MATCH, PINNED_CHANGED }

    data class Status(val state: State, val pinned: String, val presented: String)

    fun key(host: String, port: Int): String =
        "${host.trim().trimEnd('.').lowercase(Locale.US)}:$port"

    fun normalize(fingerprint: String): String =
        fingerprint.filter { it.isLetterOrDigit() }.lowercase(Locale.US)

    fun isValid(fingerprint: String): Boolean =
        normalize(fingerprint).let { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }

    fun pinned(host: String, port: Int): String = prefs?.getString(key(host, port), "").orEmpty()

    /** Pure state decision, unit tested. */
    fun decide(pinned: String, presented: String): State = when {
        presented.isBlank() && pinned.isBlank() -> State.NO_CERT_SEEN
        pinned.isBlank() -> State.NOT_PINNED
        presented.isBlank() -> State.PINNED_NOT_SEEN
        normalize(pinned) == normalize(presented) -> State.PINNED_MATCH
        else -> State.PINNED_CHANGED
    }

    /**
     * Loads the stored pin (or clears it) in the Rust engine; call before every IPP
     * operation. When the store is not attached the engine is left untouched: an
     * unreadable store must never clear a pin the engine already enforces.
     */
    fun apply(host: String, port: Int) {
        if (host.isBlank()) return
        val store = prefs ?: return
        RustNetBridge.setIppTlsPin(host, port, store.getString(key(host, port), "").orEmpty())
    }

    fun status(host: String, port: Int): Status {
        val p = pinned(host, port)
        val seen = RustNetBridge.lastIppTlsFingerprint(host, port)
        return Status(decide(p, seen), p, seen)
    }

    enum class TrustOutcome { PINNED, INVALID_FINGERPRINT, NOT_PRESENTED_NOW, CERT_CHANGED_SINCE_SHOWN, STORE_UNAVAILABLE }

    /**
     * Explicit user trust of the certificate THE USER WAS SHOWN. [shown] is the
     * fingerprint the dialog displayed. The pin is only stored when the printer
     * still presents exactly that certificate, and the pin stored is [shown], never
     * whatever the printer happens to present at tap time.
     */
    fun trustShown(host: String, port: Int, shown: String): TrustOutcome {
        val fp = normalize(shown)
        if (!isValid(fp)) return TrustOutcome.INVALID_FINGERPRINT
        val current = normalize(RustNetBridge.lastIppTlsFingerprint(host, port))
        if (current.isEmpty()) return TrustOutcome.NOT_PRESENTED_NOW
        if (current != fp) return TrustOutcome.CERT_CHANGED_SINCE_SHOWN
        return if (trust(host, port, fp)) TrustOutcome.PINNED else TrustOutcome.STORE_UNAVAILABLE
    }

    fun trust(host: String, port: Int, fingerprint: String): Boolean {
        val fp = normalize(fingerprint)
        if (!isValid(fp)) return false
        val store = prefs ?: return false
        store.edit().putString(key(host, port), fp).apply()
        apply(host, port)
        return true
    }

    fun clear(host: String, port: Int) {
        prefs?.edit()?.remove(key(host, port))?.apply()
        apply(host, port)
    }
}
