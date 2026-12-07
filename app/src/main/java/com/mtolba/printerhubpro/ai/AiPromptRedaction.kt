package com.mtolba.printerhubpro.ai

/**
 * Removes network addresses and file paths from a prompt before it leaves the device.
 *
 * The consent screen tells the user the provider gets the printer's model, its live status, its
 * diagnostics, the last few print attempts, the earlier messages in the chat and the typed
 * question, and no address. The structured snapshots carry no address, but diagnostic text is free
 * form and can hold an IP, a URL, an mDNS name or a local file path, so the finished prompt is
 * scrubbed once here instead of trusting every field to stay clean. A print attempt's message is
 * scrubbed again where it is serialised, because that field is copied verbatim from the print path.
 */
internal object AiPromptRedaction {

    const val PLACEHOLDER = "<address removed>"

    private val urlPattern =
        Regex("(?i)\\b(ipp|ipps|http|https|socket|lpd|smb|file|content)://[^\\s\"'<>]+")
    private val ipv4Pattern = Regex("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b")
    private val mdnsPattern = Regex("(?i)\\b[a-z0-9][a-z0-9-]*\\.local\\b")

    /**
     * Absolute file paths, POSIX and Windows. An exception from the print path can carry the
     * document's own path, and the document's file name is the user's business, not the provider's.
     * The first segment has to be a word of two characters or more, so a date such as 3/4/2026 is
     * not mistaken for a path.
     */
    private val posixPathPattern = Regex("(?<![\\w.-])/(?:[A-Za-z0-9._-]{2,}/)+[^\\s\"'<>]*")
    private val windowsPathPattern =
        Regex("(?i)(?<![\\w.-])[a-z]:\\\\(?:[^\\s\"'<>\\\\]{2,}\\\\)+[^\\s\"'<>\\\\]*")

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
        out = posixPathPattern.replace(out, PLACEHOLDER)
        out = windowsPathPattern.replace(out, PLACEHOLDER)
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
