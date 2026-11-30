package com.mtolba.printerhubpro.network

/**
 * Phase 1 (P0): decides whether a host is on a private / local network.
 *
 * Plain-HTTP traffic (eSCL scanning, printer web pages) is only ever allowed to
 * private-LAN addresses. Pure string parsing: no DNS lookup, no network access.
 *  - IPv4: 10/8, 172.16/12, 192.168/16, 169.254/16 (link-local), 127/8 (loopback)
 *  - IPv6: ::1, fc00::/7 (unique local), fe80::/10 (link-local)
 *  - Names: *.local (mDNS), *.lan, *.home.arpa and single-label names ("hp-printer")
 */
object PrivateNetworkGuard {

    fun isPrivateLanHost(rawHost: String): Boolean {
        val host = rawHost.trim().trim('[', ']').trimEnd('.').lowercase()
        if (host.isEmpty()) return false
        val v4 = parseIpv4(host)
        if (v4 != null) return isPrivateIpv4(v4)
        if (host.contains(':')) return isPrivateIpv6(host)
        if (host == "localhost") return true
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
        return !host.contains('.')
    }

    private fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for (i in 0..3) {
            val value = parts[i].toIntOrNull() ?: return null
            if (value !in 0..255 || parts[i].length > 3) return null
            out[i] = value
        }
        return out
    }

    private fun isPrivateIpv4(o: IntArray): Boolean = when {
        o[0] == 10 -> true
        o[0] == 172 && o[1] in 16..31 -> true
        o[0] == 192 && o[1] == 168 -> true
        o[0] == 169 && o[1] == 254 -> true
        o[0] == 127 -> true
        else -> false
    }

    private fun isPrivateIpv6(host: String): Boolean {
        val h = host.substringBefore('%')
        if (h == "::1") return true
        val first = h.substringBefore(':')
        if (first.isEmpty()) return false
        val word = first.toIntOrNull(16) ?: return false
        return (word and 0xFE00) == 0xFC00 || (word and 0xFFC0) == 0xFE80
    }
}
