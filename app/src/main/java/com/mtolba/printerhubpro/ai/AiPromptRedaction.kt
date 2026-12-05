package com.mtolba.printerhubpro.ai

/**
 * Removes network addresses from a prompt before it leaves the device.
 *
 * The consent screen tells the user the provider gets the printer's name and model, its live
 * status, its diagnostics, the last few print attempts and the typed question, and no address.
 * The structured snapshots no longer carry one, but diagnostic text is free form and can hold an
 * IP, a URL or an mDNS name, so the finished prompt is scrubbed once here instead of trusting
 * every field to stay clean.
 */
internal object AiPromptRedaction {

    const val PLACEHOLDER = "<address removed>"

    private val urlPattern = Regex("(?i)\\b(ipp|ipps|http|https|socket|lpd|smb)://[^\\s\"'<>]+")
    private val ipv4Pattern = Regex("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b")
    private val mdnsPattern = Regex("(?i)\\b[a-z0-9][a-z0-9-]*\\.local\\b")

    /** Anything shorter is a fragment that would eat unrelated words, not an address. */
    private const val MIN_LITERAL_LENGTH = 3

    /**
     * [literals] are names the caller knows exactly (the printer's hostname and resolved address).
     * They are removed as whole tokens, so "hp-office" goes without touching a word of the
     * diagnostics text around it. The patterns run first: a literal that is a prefix of an address
     * or sits inside a URL would otherwise leave fragments behind.
     */
    fun scrub(text: String, literals: List<String> = emptyList()): String {
        var out = urlPattern.replace(text, PLACEHOLDER)
        out = ipv4Pattern.replace(out, PLACEHOLDER)
        out = mdnsPattern.replace(out, PLACEHOLDER)
        for (literal in literals) {
            val trimmed = literal.trim()
            if (trimmed.length < MIN_LITERAL_LENGTH) continue
            val token = Regex("(?<![\\w.-])" + Regex.escape(trimmed) + "(?![\\w.-])", RegexOption.IGNORE_CASE)
            out = token.replace(out, PLACEHOLDER)
        }
        return out
    }
}
