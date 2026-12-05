package com.mtolba.printerhubpro.faults.web

/** Small, dependency-free HTML helpers for the vendor parsers. The app has no HTML parser dependency and these pages are static tables. */
internal object HtmlText {
    private val entities = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "rsquo" to "'", "lsquo" to "'", "rdquo" to "\"", "ldquo" to "\"", "ndash" to "-", "mdash" to "-",
        "hellip" to "...", "reg" to "(R)", "trade" to "(TM)", "deg" to "deg"
    )
    private val entityRe = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
    private val tagRe = Regex("<[^>]*>")
    private val scriptRe = Regex("<(script|style)\\b[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val commentRe = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val wsRe = Regex("\\s+")
    private val spaceBeforePunctRe = Regex("\\s+([,.;:!?])")
    private val spaceBeforeApostropheRe = Regex("\\s+'")

    fun decode(s: String): String = entityRe.replace(s) { m ->
        val g = m.groupValues[1]
        when {
            g.startsWith("#x") || g.startsWith("#X") -> g.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            g.startsWith("#") -> g.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            else -> entities[g.lowercase()] ?: m.value
        }
    }

    /** Visible text of an HTML fragment: scripts, styles, comments and tags dropped, entities decoded, whitespace collapsed. */
    fun text(fragment: String): String {
        val noScript = commentRe.replace(scriptRe.replace(fragment, " "), " ")
        val noTags = tagRe.replace(noScript, " ")
        // A tag between a word and its punctuation ("printer</span>'s", "tray</span>,") would otherwise leave a space.
        val spaced = wsRe.replace(decode(noTags), " ")
            .replace(spaceBeforePunctRe, "$1")
            .replace(spaceBeforeApostropheRe, "'")
        return spaced.trim()
    }

    /** Text with block ends kept as separators, so paragraphs and list items stay separate. */
    fun blocks(fragment: String): List<String> {
        val marked = Regex("</(p|li|div|tr|br)\\s*>|<br\\s*/?>", RegexOption.IGNORE_CASE).replace(fragment, "\u0001")
        return marked.split('\u0001').map { text(it) }.filter { it.isNotEmpty() }
    }

    /** All non-overlapping, case-insensitive matches of `<tag ...>...</tag>` at this nesting level of the regex (non-nested tags such as tr/td/th). */
    fun elements(html: String, tag: String): List<Pair<String, String>> {
        val re = Regex("<$tag(\\s[^>]*)?>(.*?)</$tag\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return re.findAll(html).map { (it.groupValues[1]) to it.groupValues[2] }.toList()
    }

    fun norm(s: String): String = wsRe.replace(s.lowercase().replace(Regex("[^a-z0-9]+"), " "), " ").trim()
}

/** Inner HTML of every top-level `<div class="NAME">` in [html], with nested divs balanced. Nested ones are not returned separately. */
internal fun HtmlText.classDivs(html: String, name: String): List<String> {
    val open = Regex("<div\\s[^>]*class=\"[^\"]*\\b${Regex.escape(name)}\\b[^\"]*\"[^>]*>", RegexOption.IGNORE_CASE)
    val tag = Regex("<(/?)div\\b[^>]*>", RegexOption.IGNORE_CASE)
    val out = ArrayList<String>()
    var pos = 0
    while (true) {
        val start = open.find(html, pos) ?: break
        var depth = 1
        var cursor = start.range.last + 1
        var end = -1
        while (depth > 0) {
            val t = tag.find(html, cursor) ?: break
            depth += if (t.groupValues[1].isEmpty()) 1 else -1
            if (depth == 0) end = t.range.first
            cursor = t.range.last + 1
        }
        if (end < 0) break
        out += html.substring(start.range.last + 1, end)
        pos = cursor
    }
    return out
}

/** Character ranges of every top-level `<tag class="...NAME...">...</tag>`, nested ones included inside their parent's range. */
internal fun HtmlText.classRanges(html: String, tag: String, name: String): List<IntRange> {
    val open = Regex("<$tag\\s[^>]*class=\"[^\"]*\\b${Regex.escape(name)}\\b[^\"]*\"[^>]*>", RegexOption.IGNORE_CASE)
    val any = Regex("<(/?)$tag\\b[^>]*>", RegexOption.IGNORE_CASE)
    val out = ArrayList<IntRange>()
    var pos = 0
    while (true) {
        val start = open.find(html, pos) ?: break
        var depth = 1
        var cursor = start.range.last + 1
        var end = -1
        while (depth > 0) {
            val t = any.find(html, cursor) ?: break
            depth += if (t.groupValues[1].isEmpty()) 1 else -1
            cursor = t.range.last + 1
            if (depth == 0) end = cursor
        }
        if (end < 0) break
        out += start.range.first until end
        pos = cursor
    }
    return out
}

/** Merges overlapping or touching ranges so several can be removed from one string without invalidating each other. */
internal fun mergeRanges(ranges: List<IntRange>): List<IntRange> {
    if (ranges.isEmpty()) return emptyList()
    val sorted = ranges.sortedBy { it.first }
    val out = ArrayList<IntRange>()
    var start = sorted[0].first
    var end = sorted[0].last
    for (r in sorted.drop(1)) {
        if (r.first <= end + 1) {
            if (r.last > end) end = r.last
        } else {
            out += start..end
            start = r.first
            end = r.last
        }
    }
    out += start..end
    return out
}
