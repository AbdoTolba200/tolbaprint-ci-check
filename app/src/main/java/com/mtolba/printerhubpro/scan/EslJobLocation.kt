package com.mtolba.printerhubpro.scan

import java.net.URL

/**
 * Pure check for the Location header an eSCL scanner returns after job creation. The job URL is
 * used for GETs and the cleanup DELETE, so it must point at the same scanner, port and scheme we
 * probed, and nowhere else.
 */
object EslJobLocation {
    /**
     * Returns the absolute job URL when it is safe to use, else null.
     * [base] is `http://host:port`, [expectedHost] and [expectedPort] are what was probed.
     */
    fun accept(base: String, location: String, expectedHost: String, expectedPort: Int): String? {
        val raw = location.trim()
        if (raw.isEmpty()) return null
        val url = runCatching { URL(URL("$base/"), raw) }.getOrNull() ?: return null
        if (!url.protocol.equals("http", ignoreCase = true)) return null
        if (!url.host.equals(expectedHost.trim(), ignoreCase = true)) return null
        val port = if (url.port == -1) 80 else url.port
        if (port != expectedPort) return null
        if (!url.userInfo.isNullOrEmpty()) return null
        return url.toString()
    }
}
