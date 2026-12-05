package com.mtolba.printerhubpro.faults.web

/**
 * Canon imageRUNNER "Countermeasures for Each Error Code", the HTML user's guide (the PDF prints the same guide).
 *
 * Every code is an `<h3>` heading, "#001", followed by repeating pairs: the cause in a red bold span, then one or more
 * remedies, then an optional cross-reference link. Codes carry several causes, each with its own remedy, so the
 * causes stay separate and each step keeps the cause it answers.
 *
 * Cross-reference links ("Loading Paper") are dropped: they point at another page, they are not something the user
 * does. A code whose only content is a cross-reference therefore comes back with no steps, which the provider reports
 * as "no step the user can take" rather than filling the gap.
 */
internal object CanonLaserDocParser : VendorDocParser {
    override val vendor = "canon"

    private val heading = Regex("<h3[^>]*>\\s*(?:<a[^>]*>\\s*</a>)?\\s*(#[0-9A-Za-z]+)\\s*</h3>", RegexOption.IGNORE_CASE)
    private val redCause = Regex(
        "<div\\s[^>]*class=\"text\"[^>]*>\\s*<span\\s[^>]*class=\"[^\"]*bold\\+color_red[^\"]*\"[^>]*>(.*?)</span>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    // Remedies are "list_level1" almost everywhere, but #919 uses a plain "list" and #866 uses "list_level0".
    private val remedy = Regex(
        "<div\\s[^>]*class=\"list(?:_level[0-9]+)?\"[^>]*>(.*?)</div>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    override fun parse(html: String): List<DocEntry>? {
        val start = html.indexOf("CONTENT_START")
        if (start < 0) return null
        val heads = heading.findAll(html, start).toList()
        if (heads.isEmpty()) return null
        val entries = ArrayList<DocEntry>()
        for ((i, h) in heads.withIndex()) {
            val label = h.groupValues[1]
            val body = html.substring(h.range.last + 1, if (i + 1 < heads.size) heads[i + 1].range.first else html.length)
            // A code with no cause and no remedy is kept as an entry with no steps: the page does list the code, and
            // "listed but nothing to do" is a different, more honest answer than "the page does not list this fault".
            val causes = causes(body)
            entries += DocEntry(label, causes.joinToString(" ") { it.cause ?: "" }, causes)
        }
        return entries.ifEmpty { null }
    }

    /** Walks the body in document order: a red cause opens a group, the remedies after it belong to it. */
    private fun causes(body: String): List<DocCause> {
        val marks = ArrayList<Pair<Int, String>>()
        for (m in redCause.findAll(body)) marks += m.range.first to ("cause:" + HtmlText.text(m.groupValues[1]))
        for (m in remedy.findAll(body)) marks += m.range.first to ("step:" + HtmlText.text(m.groupValues[1]))
        marks.sortBy { it.first }
        val out = ArrayList<DocCause>()
        var cause: String? = null
        var steps = ArrayList<String>()
        fun flush() {
            if (cause != null || steps.isNotEmpty()) out += DocCause(cause, steps.toList())
            cause = null
            steps = ArrayList()
        }
        for ((_, mark) in marks) {
            if (mark.startsWith("cause:")) {
                flush()
                cause = mark.removePrefix("cause:").trim().ifEmpty { null }
            } else {
                val step = mark.removePrefix("step:").trim()
                if (step.isNotEmpty()) steps += step
            }
        }
        flush()
        return out.filter { it.steps.isNotEmpty() || it.cause != null }
    }
}
