package com.mtolba.printerhubpro.security

import android.content.Context
import android.content.SharedPreferences

/** The networks the user confirmed as trusted (spec 42.3). Only an explicit [confirm] adds one. */
object TrustedNetworks {
    private const val PREFS = "trusted_networks_v1"
    private const val KEY = "ids"
    @Volatile private var prefs: SharedPreferences? = null

    fun attach(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    fun confirmed(): Set<String> = prefs?.getStringSet(KEY, emptySet())?.toSet().orEmpty()

    fun confirm(networkId: String): Boolean {
        if (networkId.isBlank()) return false
        val p = prefs ?: return false
        p.edit().putStringSet(KEY, confirmed() + networkId).apply()
        return true
    }

    fun forget(networkId: String) {
        val p = prefs ?: return
        p.edit().putStringSet(KEY, confirmed() - networkId).apply()
    }
}
