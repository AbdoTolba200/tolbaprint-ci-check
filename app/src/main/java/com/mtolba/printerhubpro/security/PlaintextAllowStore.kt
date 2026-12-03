package com.mtolba.printerhubpro.security

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/**
 * Spec 22.1: the user's per-printer choice to let a document leave over plain ipp:// because the printer
 * cannot do TLS. Default is NOT allowed. Only an explicit [set] allows it. Keyed like the TLS pins (host:port).
 */
object PlaintextAllowStore {
    private const val PREFS = "plaintext_allow_v1"
    @Volatile private var prefs: SharedPreferences? = null

    fun attach(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    fun key(host: String, port: Int): String = "${host.trim().trimEnd('.').lowercase(Locale.US)}:$port"

    fun allowed(host: String, port: Int): Boolean = prefs?.getBoolean(key(host, port), false) ?: false

    fun set(host: String, port: Int, allow: Boolean): Boolean {
        val p = prefs ?: return false
        if (allow) p.edit().putBoolean(key(host, port), true).apply() else p.edit().remove(key(host, port)).apply()
        return true
    }
}
