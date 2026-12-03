package com.mtolba.printerhubpro.network

/**
 * Spec 42.3: no automatic connection on a public or untrusted network without the user's confirmation.
 * Pure decision. [localAddress] is the phone's own address on the active network, [networkId] a stable id the
 * caller derives for it (for example a hash of SSID + gateway), [confirmedIds] the networks the user confirmed.
 * Unknown input never counts as trusted.
 */
object NetworkTrustGate {
    enum class Decision { ALLOW, ASK_USER, BLOCK_PUBLIC }

    fun decide(localAddress: String, networkId: String, confirmedIds: Set<String>): Decision {
        if (localAddress.isBlank() || !PrivateNetworkGuard.isPrivateLanHost(localAddress)) return Decision.BLOCK_PUBLIC
        if (networkId.isBlank()) return Decision.ASK_USER
        return if (networkId in confirmedIds) Decision.ALLOW else Decision.ASK_USER
    }

    /**
     * Stable id of the network the phone is on: SHA-256 of gateway, prefix length and network address, first 16 hex
     * characters. Blank when the address cannot be parsed. Not an SSID (that needs a location permission).
     */
    fun networkId(localAddress: String, prefixLength: Int, gateway: String): String {
        val parts = localAddress.split('.')
        if (parts.size != 4 || gateway.isBlank() || prefixLength !in 1..32) return ""
        var ip = 0L
        for (p in parts) {
            val v = p.toIntOrNull() ?: return ""
            if (v !in 0..255) return ""
            ip = (ip shl 8) or v.toLong()
        }
        val mask = (0xFFFFFFFFL shl (32 - prefixLength)) and 0xFFFFFFFFL
        val net = ip and mask
        val text = "${gateway.trim()}|$prefixLength|$net"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { String.format("%02x", it) }.take(16)
    }

    data class Evaluation(val evaluated: Boolean, val decision: Decision, val networkId: String, val readable: Boolean)

    /**
     * Fail-closed evaluation from raw facts. No IPv4 LAN at all (cellular only, no network) = nothing to scan, not
     * evaluated, allowed. A non-private address = BLOCK_PUBLIC. A private address whose gateway or prefix cannot be
     * read is unknown, so untrusted: ASK_USER with a fallback id (assumed /24, placeholder gateway) the user can
     * confirm. Otherwise the normal [decide].
     */
    fun evaluate(
        hasIpv4Lan: Boolean,
        localAddress: String,
        prefixLength: Int,
        gateway: String,
        confirmedIds: Set<String>
    ): Evaluation {
        if (!hasIpv4Lan) return Evaluation(false, Decision.ALLOW, "", true)
        if (!PrivateNetworkGuard.isPrivateLanHost(localAddress)) return Evaluation(true, Decision.BLOCK_PUBLIC, "", true)
        val readable = gateway.isNotBlank() && prefixLength in 1..32
        val id = networkId(localAddress, if (prefixLength in 1..32) prefixLength else 24, gateway.ifBlank { "0.0.0.0" })
        return Evaluation(true, decide(localAddress, id, confirmedIds), id, readable)
    }

    /** True when printing, discovery or probing may start without asking. */
    fun mayConnectAutomatically(localAddress: String, networkId: String, confirmedIds: Set<String>): Boolean =
        decide(localAddress, networkId, confirmedIds) == Decision.ALLOW
}
