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

    enum class State { NO_CERT_SEEN, NOT_PINNED, PINNED_MATCH, PINNED_CHANGED }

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
        presented.isBlank() -> State.PINNED_MATCH
        normalize(pinned) == normalize(presented) -> State.PINNED_MATCH
        else -> State.PINNED_CHANGED
    }

    /** Loads the stored pin (or clears it) in the Rust engine; call before every IPP operation. */
    fun apply(host: String, port: Int) {
        if (host.isBlank()) return
        RustNetBridge.setIppTlsPin(host, port, pinned(host, port))
    }

    fun status(host: String, port: Int): Status {
        val p = pinned(host, port)
        val seen = RustNetBridge.lastIppTlsFingerprint(host, port)
        return Status(decide(p, seen), p, seen)
    }

    /** Explicit user trust of the certificate the printer last presented. False when none or invalid. */
    fun trustPresented(host: String, port: Int): Boolean {
        val seen = normalize(RustNetBridge.lastIppTlsFingerprint(host, port))
        if (!isValid(seen)) return false
        return trust(host, port, seen)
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
