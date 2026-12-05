package com.mtolba.printerhubpro.security

import android.content.Context
import android.content.SharedPreferences

/**
 * Spec 42.4: "إشعار واضح بأن التطبيق سيفحص الشبكة" - the user was shown the notice that the app is about to
 * scan the local network, and continued.
 *
 * The engine refuses a sweep without this acknowledgement (`NOTICE_NOT_ACKNOWLEDGED`), so the flag is set by a
 * UI that actually showed the notice (the Flutter gate before a scan, the Compose scan screen) and never by a
 * default, a build flag or a caller that merely intends to scan. It is not a user preference: there is no
 * switch for it and nothing in settings can turn it on.
 *
 * Once shown, the user has seen it; the notice is shown again before every scan by the UI, so this records
 * "has been shown", not "may scan without asking".
 */
object ScanNoticeStore {
    private const val PREFS = "scan_notice_v1"
    private const val KEY = "acknowledged"
    @Volatile private var prefs: SharedPreferences? = null

    fun attach(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** True only after a UI recorded that the notice was shown. Unknown storage reads as not acknowledged. */
    fun acknowledged(context: Context? = null): Boolean {
        if (context != null) attach(context)
        return prefs?.getBoolean(KEY, false) ?: false
    }

    /** Records the acknowledgement. False when storage is not attached, so the caller cannot claim it was saved. */
    fun acknowledge(): Boolean {
        val p = prefs ?: return false
        p.edit().putBoolean(KEY, true).apply()
        return true
    }
}

/**
 * 42.4: a sweep starts only after the notice has been shown. A blank notice is a failure to obtain
 * it, not permission to scan: the engine refuses a sweep without the acknowledgement, so a scan
 * started here would reach the user as "no printers found" instead of as an error.
 */
object ScanStartGate {
    const val NOTICE_UNAVAILABLE = "NOTICE_UNAVAILABLE"

    /** "" when a scan may start (the notice is shown first), or the reason it must not. */
    fun refusalCode(scanNotice: String): String = if (scanNotice.isBlank()) NOTICE_UNAVAILABLE else ""
}
