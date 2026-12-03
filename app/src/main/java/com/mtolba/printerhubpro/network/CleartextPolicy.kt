package com.mtolba.printerhubpro.network

import java.net.URI

/**
 * Spec 22.1: the platform network-security config cannot express CIDR ranges, so it has to stay open to
 * plain HTTP for printer web pages and eSCL. This is the in-code rule that closes it again: plain http://
 * is allowed only to a private LAN host; https is always allowed; anything else is refused.
 * Documents never use this path (IPP documents are gated in the engine).
 */
object CleartextPolicy {
    fun allows(url: String): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme == "https") return true
        if (scheme != "http") return false
        val host = uri.host ?: return false
        return PrivateNetworkGuard.isPrivateLanHost(host)
    }
}
