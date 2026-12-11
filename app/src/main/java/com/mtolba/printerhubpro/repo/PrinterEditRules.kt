package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.model.PrinterDevice
import java.net.URI

/** 15.1 Edit Printer checks. Pure. Returns a reason code or null when the edit is fine. Written, not compiled, not run. */
object PrinterEditRules {
    const val MAX_NOTES = 2000
    private val hostName = Regex("^(?=.{1,253}$)([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")
    private val ipv4Shape = Regex("^[0-9]+(\\.[0-9]+){3}$")

    fun isValidAddress(raw: String): Boolean {
        val t = raw.trim()
        if (t.isEmpty()) return false
        if (ipv4Shape.matches(t)) {
            return t.split('.').all { it.length <= 3 && (it.toIntOrNull() ?: 256) in 0..255 }
        }
        // A name whose last label is all digits is not a host name (RFC 3696); "1.2.3" is a malformed IPv4, not a host.
        if (t.substringAfterLast('.').all { it.isDigit() }) return false
        return hostName.matches(t)
    }

    fun check(address: String?, notes: String?): String? {
        if (address != null && !isValidAddress(address)) return "BAD_ADDRESS"
        if (notes != null && notes.length > MAX_NOTES) return "NOTES_TOO_LONG"
        return null
    }
}

/**
 * 15.1 Open Printer Web Interface. The page is the printer's own: a stored web address is used only when it is
 * plain http(s), carries no login in the address, and points at the printer itself or a private address. Otherwise
 * the address is built from the printer's own IP and web port, and only when the printer reported a web service.
 */
object PrinterWebInterface {
    fun urlFor(p: PrinterDevice): String? = urlFor(p.ip, p.webUrl, p.webSupported, p.webPort, p.hostName)

    fun urlFor(ip: String, storedUrl: String, webSupported: Boolean, webPort: Int, hostName: String = ""): String? {
        val host = ip.trim()
        val stored = storedUrl.trim()
        if (stored.isNotEmpty() && stored.length <= 2048) {
            val uri = runCatching { URI(stored) }.getOrNull()
            val scheme = uri?.scheme?.lowercase()
            val h = uri?.host?.lowercase().orEmpty()
            val ok = uri != null && (scheme == "http" || scheme == "https") && uri.userInfo.isNullOrBlank() && h.isNotEmpty() &&
                (h == host.lowercase() || (hostName.isNotBlank() && h == hostName.lowercase()) || isPrivate(h))
            if (ok) return stored
        }
        if (host.isEmpty() || !PrinterEditRules.isValidAddress(host) || !webSupported) return null
        val port = if (webPort in 1..65535) webPort else 80
        return when (port) {
            80 -> "http://$host"
            443 -> "https://$host"
            else -> "http://$host:$port"
        }
    }

    /**
     * 51.65: the private-range rule has one owner, and it is the engine's is_private_lan_host. This used to be a
     * second copy - 10/8, 192.168/16, 172.16-31, 169.254/16 and .local, with no loopback and no IPv6 - which
     * disagreed with the repository's copy on loopback and on IPv6 without anything failing.
     *
     * The engine's rule is the considered one: the union of the two copies plus .lan, .home.arpa and single-label
     * names, and loopback refused on purpose, so a stored address can never point the web interface at the device
     * itself. The call is synchronous; it needs the native runtime, which every caller has outside a JVM test, and a
     * JVM test points RustNetBridge.privateLanHostOverrideForTest at the same corpus the engine's own test uses.
     *
     * What this changes for the one caller: a stored URL on 127.0.0.1 stops counting as private and the interface
     * falls back to the address built from the printer's IP, while a stored URL on a single-label name or .lan now
     * counts where it did not before.
     */
    fun isPrivate(h: String): Boolean = com.mtolba.printerhubpro.nativecore.RustNetBridge.isPrivateLanHost(h)
}
