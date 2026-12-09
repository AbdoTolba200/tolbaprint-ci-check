package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.net.URI

/**
 * Spec 22.1: the platform network-security config cannot express CIDR ranges, so it has to stay open to
 * plain HTTP for printer web pages and eSCL. This is the in-code rule that closes it again: plain http://
 * is allowed only to a private LAN host; https is always allowed; anything else is refused.
 * Documents never use this path (IPP documents are gated in the engine).
 *
 * The private-LAN answer is the engine's ([RustNetBridge.isPrivateLanHost]); this file keeps only the
 * scheme rule, which is the part that belongs to the HTTP client this policy guards. [hostCheck] is a
 * seam for tests that cannot load the native library - they pass the corpus answer, never a second copy
 * of the rule.
 */
object CleartextPolicy {
    fun allows(url: String, hostCheck: (String) -> Boolean = { RustNetBridge.isPrivateLanHost(it) }): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme == "https") return true
        if (scheme != "http") return false
        val host = uri.host ?: return false
        return hostCheck(host)
    }
}
