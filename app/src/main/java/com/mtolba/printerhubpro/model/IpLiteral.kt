package com.mtolba.printerhubpro.model

/**
 * 51.73: is this token an address literal, or a name?
 *
 * One parser, because the app asked this question in two places and answered it twice with the same
 * character test: `PrinterRepository.isLiteralIpAddress` (which decides whether a discovered host is a
 * resolved address, whether a probe gets a host, and whether a request may be built) and
 * `HostShape.urlHost` (which brackets a token as an IPv6 host). A character test answers "these are the
 * right letters", not "this is an address", so both accepted `::::`, `1::2::3`, `12345::` and nine
 * groups, and both refused `fe80::1%wlan0`, which is a real link-local address with its zone.
 *
 * What is checked here is the text form only (RFC 4291 section 2.2, plus the RFC 6874 zone suffix):
 *  - eight 16-bit groups of 1 to 4 hex digits, with `::` compressing one or more of them at most once;
 *  - a dotted-quad tail counts as the last two groups (`::ffff:10.0.0.1`);
 *  - an optional `%zone` on the end, which link-local addresses carry on a host with several interfaces.
 *
 * What this patch does NOT do, named so nobody reads the row as closed: the callers are untouched, and
 * one of them still decides a host by falling back rather than by this parser -
 * PrinterRepository.kt:8660, `hostTokens.firstOrNull { isLiteralIpAddress(it) } ?: hostTokens.first()`,
 * hands the first token to the probe when no token looks like a literal, so an invalid spelling can
 * still be probed there. That is a separate read with a separate patch; it decides which host a probe is
 * aimed at, which is not a line to change on a sentence nobody has finished reading.
 *
 * What is NOT decided here: whether the address is worth sending to. The unspecified address and
 * loopback parse as literals and are refused by [isHostLiteral], which says why, rather than by the
 * character test that used to refuse them by accident.
 */
object IpLiteral {

    /** True when [raw] is an address literal in text form, with or without a zone. */
    fun isLiteral(raw: String): Boolean = parse(raw) != null

    /**
     * True when [raw] is a literal address a host position may carry: a real address, not the
     * unspecified one and not loopback. `::` parses and is refused here, because a printer is never at
     * the unspecified address; that refusal is this rule's, not the parser's.
     */
    fun isHostLiteral(raw: String): Boolean {
        val address = addressOnly(raw) ?: return false
        val lower = address.lowercase()
        if (lower == "::" || lower == "0:0:0:0:0:0:0:0") return false
        // Loopback in both its IPv6 spellings, for the same reason 127/8 is refused: a printer is not
        // the phone itself, and a scan aimed at the device can never answer.
        if (lower == "::1" || lower == "0:0:0:0:0:0:0:1") return false
        if (lower.startsWith("::ffff:")) {
            // An IPv4-mapped address is the IPv4 address it maps; judge that one.
            return isHostLiteral(lower.removePrefix("::ffff:"))
        }
        if (lower == "127.0.0.1" || lower.startsWith("127.")) return false
        if (lower == "0.0.0.0") return false
        return true
    }

    /** [raw] without brackets and without its zone, or null when it is not a literal. */
    fun addressOnly(raw: String): String? = parse(raw)?.first

    /** The zone of [raw] (the part after `%`), or empty when it carries none. */
    fun zone(raw: String): String = parse(raw)?.second.orEmpty()

    /**
     * [raw] as it may stand in a URL's host position, or null.
     *
     * An IPv6 literal comes back in brackets because that is how a URL carries one, and its zone is
     * percent-encoded as `%25` for the same reason. Nothing is repaired.
     */
    fun urlHost(raw: String): String? {
        val parsed = parse(raw) ?: return null
        val (address, zone) = parsed
        if (!isHostLiteral(raw)) return null
        return if (address.contains(':')) {
            val encoded = if (zone.isEmpty()) "" else "%25$zone"
            "[$address$encoded]"
        } else {
            address
        }
    }

    /**
     * 51.73: which token a probe may be aimed at, or null when none may be.
     *
     * The callers used to take the first literal and fall back to the first token of any kind, so a
     * token that is neither a literal nor a name was aimed at as if it were an address and this
     * parser's answer never reached the decision. A literal still wins; a well-formed host name is
     * still allowed, because a printer known only by its mDNS name is probed by that name; anything
     * else - a mistyped IPv6 such as `1::2::3`, a bare `::::`, a token with a space or a scheme in it -
     * returns null, and the caller does not probe rather than guessing a host.
     */
    fun probeHost(tokens: Collection<String>): String? {
        val clean = tokens.map { it.trim() }.filter { it.isNotEmpty() }
        // 51.73: isHostLiteral, not isLiteral. A literal this object has already refused as a host -
        // loopback, the unspecified address - must not be aimed at, and picking with isLiteral here
        // handed back exactly the addresses isHostLiteral rules out one function up: the object
        // contradicting itself.
        clean.firstOrNull { isHostLiteral(it) }?.let { return it }
        // And a token that parses as a literal but was refused is not offered to the name branch
        // either. "0.0.0.0" and "127.0.0.1" pass isHostName - dot-separated labels of digits are
        // well-formed names by that rule - so without this they would come back as names after the
        // literal branch correctly declined them. A token that parses as an address IS an address,
        // and this object has ruled it out as a host.
        return clean.firstOrNull { !isLiteral(it) && isHostName(it) }
    }

    /**
     * A host name a probe may be sent to: dot-separated labels of letters, digits and hyphens, each
     * 1 to 63 characters and not starting or ending with a hyphen, 253 characters at most, with an
     * optional trailing dot. Not a parser for every name the DNS allows; a filter that refuses what
     * is obviously not a host, which is what the callers need before aiming a request.
     */
    private fun isHostName(raw: String): Boolean {
        val token = raw.trim().removeSuffix(".")
        if (token.isEmpty() || token.length > 253) return false
        return token.split('.').all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                label.first() != '-' && label.last() != '-' &&
                label.all { it.isLetterOrDigit() || it == '-' }
        }
    }

    private fun parse(raw: String): Pair<String, String>? {
        val token = raw.trim().removeSurrounding("[", "]").trim()
        if (token.isEmpty() || token.length > 253) return null
        val percent = token.indexOf('%')
        val address = if (percent >= 0) token.substring(0, percent) else token
        val zone = if (percent >= 0) token.substring(percent + 1) else ""
        if (percent >= 0) {
            if (zone.isEmpty()) return null
            val zoneOk = zone.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
            if (!zoneOk) return null
        }
        if (address.contains(':')) return if (isIpv6(address)) address to zone else null
        return if (isIpv4(address)) address to zone else null
    }

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                (part == "0" || !part.startsWith("0")) &&
                part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }

    private fun isIpv6(value: String): Boolean {
        val firstDouble = value.indexOf("::")
        if (firstDouble >= 0 && value.indexOf("::", firstDouble + 1) >= 0) return false
        val compressed = firstDouble >= 0
        val headText = if (compressed) value.substring(0, firstDouble) else value
        val tailText = if (compressed) value.substring(firstDouble + 2) else ""
        val head = groups(headText) ?: return false
        val tail = if (compressed) groups(tailText) ?: return false else emptyList()
        val headCount = countGroups(head) ?: return false
        val tailCount = countGroups(tail) ?: return false
        return if (compressed) headCount + tailCount <= 7 else headCount == 8
    }

    /** The colon-separated groups of one side of a `::`, or null when the text is malformed. */
    private fun groups(part: String): List<String>? {
        if (part.isEmpty()) return emptyList()
        val out = part.split(':')
        if (out.any { it.isEmpty() }) return null
        return out
    }

    /** How many 16-bit groups [groups] accounts for, or null when a group is not a group. */
    private fun countGroups(groups: List<String>): Int? {
        var count = 0
        for ((index, group) in groups.withIndex()) {
            if (group.contains('.')) {
                // A dotted quad is only ever the last group, and it stands for two.
                if (index != groups.lastIndex || !isIpv4(group)) return null
                count += 2
                continue
            }
            if (group.length > 4) return null
            val hex = group.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
            if (!hex) return null
            count += 1
        }
        return count
    }
}
