package com.mtolba.printerhubpro.faults.web

/**
 * The only addresses the documentation fetcher may ask for.
 *
 * The URLs come from the vendor document table, which is our own data - but this is the last place that
 * can check, and a fetcher that will GET anything it is handed is how a data file becomes a request
 * forger. So the check is here, it runs on every URL and on every redirect hop, and it is a pure
 * function of the URL string so it can be tested without a network.
 *
 * What it refuses, in the order it checks:
 *  - anything that is not `https`. No http, no file, no ftp, no scheme at all.
 *  - credentials in the URL. A page never needs them, and they are the shape of a phishing hop.
 *  - a host that is empty, or an address literal in a private, loopback, link-local, unique-local,
 *    multicast or "any" range.
 *
 * It does not resolve names - that is [HttpDocFetcher]'s job, because a name can resolve to a private
 * address and the policy has to see the answer, not the name.
 */
object DocUrlPolicy {

    /** Where a URL may go, or why it may not. */
    sealed class Verdict {
        data class Allowed(val url: String, val host: String) : Verdict()
        data class Refused(val reason: String) : Verdict()
    }

    fun check(raw: String): Verdict {
        val text = raw.trim()
        if (text.isEmpty()) return Verdict.Refused("empty")
        val schemeEnd = text.indexOf("://")
        if (schemeEnd <= 0) return Verdict.Refused("no scheme")
        val scheme = text.substring(0, schemeEnd).lowercase()
        if (scheme != "https") return Verdict.Refused("scheme $scheme")

        val rest = text.substring(schemeEnd + 3)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (authorityEnd < 0) rest else rest.substring(0, authorityEnd)
        if (authority.isEmpty()) return Verdict.Refused("no host")
        if (authority.contains('@')) return Verdict.Refused("credentials in url")

        val hostPort = if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return Verdict.Refused("bad ipv6 literal")
            authority.substring(1, close) to authority.substring(close + 1).removePrefix(":")
        } else {
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) authority.substring(0, colon) to authority.substring(colon + 1)
            else authority to ""
        }
        val host = hostPort.first.lowercase()
        val port = hostPort.second
        if (host.isEmpty()) return Verdict.Refused("no host")
        if (port.isNotEmpty() && port != "443") return Verdict.Refused("port $port")
        if (isForbiddenLiteral(host)) return Verdict.Refused("private or local address")

        return Verdict.Allowed(text, host)
    }

    /** True for an address literal this fetcher must never open. Hostnames are resolved by the caller. */
    fun isForbiddenLiteral(host: String): Boolean {
        val h = host.removePrefix("[").removeSuffix("]").lowercase()
        if (h == "localhost" || h.endsWith(".localhost") || h == "localhost.localdomain") return true
        val v4 = parseIpv4(h)
        if (v4 != null) return isForbiddenV4(v4)
        if (!h.contains(':')) return false
        return isForbiddenV6(h)
    }

    private fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for ((i, p) in parts.withIndex()) {
            if (p.isEmpty() || p.length > 3 || p.any { it !in '0'..'9' }) return null
            val v = p.toInt()
            if (v > 255) return null
            out[i] = v
        }
        return out
    }

    private fun isForbiddenV4(a: IntArray): Boolean {
        val (b0, b1) = a[0] to a[1]
        return when {
            b0 == 0 -> true                                  // 0.0.0.0/8 "this network"
            b0 == 10 -> true                                 // private
            b0 == 127 -> true                                // loopback
            b0 == 169 && b1 == 254 -> true                   // link-local
            b0 == 172 && b1 in 16..31 -> true                // private
            b0 == 192 && b1 == 168 -> true                   // private
            b0 == 100 && b1 in 64..127 -> true               // carrier-grade NAT
            b0 == 192 && b1 == 0 && a[2] == 0 -> true        // 192.0.0.0/24
            b0 == 198 && b1 in 18..19 -> true                // benchmarking
            b0 >= 224 -> true                                // multicast and reserved
            else -> false
        }
    }

    private fun isForbiddenV6(host: String): Boolean {
        val h = host.substringBefore('%')
        if (h == "::1" || h == "::") return true
        if (h.startsWith("fe80") || h.startsWith("fec0")) return true   // link-local, site-local
        if (h.startsWith("ff")) return true                              // multicast
        if (h.startsWith("fc") || h.startsWith("fd")) return true         // unique local
        if (h.startsWith("::ffff:")) {                                    // v4-mapped
            val tail = h.removePrefix("::ffff:")
            val v4 = parseIpv4(tail)
            if (v4 != null) return isForbiddenV4(v4)
        }
        return false
    }
}
