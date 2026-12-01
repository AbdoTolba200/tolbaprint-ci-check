package com.mtolba.printerhubpro.network

/** Phase 52b: pulls the first printable http(s) link out of shared text. */
object SharedLinkParser {
    private val urlRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** First valid http(s) URL in [text] (trailing punctuation trimmed), or null. */
    fun firstLink(text: String?): String? {
        if (text.isNullOrBlank()) return null
        for (m in urlRegex.findAll(text)) {
            val candidate = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
            if (UrlPrintFetcher.rejectReason(candidate) == null) return candidate
        }
        return null
    }
}
