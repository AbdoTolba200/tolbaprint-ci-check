package com.mtolba.printerhubpro.model

/**
 * 51.x: what may stand in a host position, or be dialled as an address.
 *
 * One definition, because a second one drifts. A host is an address: a literal IPv4, an IPv6 literal,
 * or a name shaped like a hostname. A model name is none of those, and "TolbaPrint Lab LP-100" in a
 * host position is the defect this rule exists to stop. It came from the SNMP sysName being stored as
 * an endpoint address, and it produced a URL no client could fetch and a dial that could not answer.
 */
object HostShape {

    /**
     * [address] as it may stand in a URL's host position, or null when it is not host-shaped.
     *
     * An IPv6 literal comes back in brackets, because that is how a URL carries one, and its zone is
     * percent-encoded for the same reason. Nothing is repaired: a token with a space, a slash, an at
     * sign, or a port glued on is not a host, and taking the spaces out of a model name would invent a
     * hostname that may not exist.
     */
    fun urlHost(address: String): String? {
        val token = address.trim()
        if (token.isEmpty() || token.length > 253) return null
        if (token.any { it.isWhitespace() }) return null
        if (token.contains(':')) {
            // 51.73: whether a token is an IPv6 literal is the parser's answer, not a character test.
            // The test this replaces bracketed anything with two colons, so "::::" came back as a host,
            // a MAC ("02:11:22:33:44:55") came back as a host, and a real scoped link-local
            // ("fe80::1%wlan0") was refused. IpLiteral decides all three.
            return IpLiteral.urlHost(token)
        }
        val allowed = token.all {
            it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '-'
        }
        if (!allowed) return null
        if (token.startsWith('.') || token.endsWith('.') || token.startsWith('-') || token.endsWith('-')) return null
        return token
    }

    /** True when [address] could be dialled as it stands. */
    fun isHostShaped(address: String): Boolean = urlHost(address) != null
}
