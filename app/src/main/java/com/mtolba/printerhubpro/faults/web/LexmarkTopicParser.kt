package com.mtolba.printerhubpro.faults.web

/**
 * Lexmark publishes the MS421 user guide as HTML: static topic pages, some holding several topics under their own
 * headings. Each topic is a heading, an ordered list of steps, and the warnings, cautions and notes that belong to a
 * step. Those warnings are kept as their own lines and classified like any other sentence, so "Do not expose the
 * imaging unit to direct light" reads as an instruction and "The inside of the printer might be hot" as context.
 *
 * The page is split on its own headings rather than read whole, because a page like "Issues with supplies" carries a
 * reset-counters procedure beside the region-mismatch answer, and reading the whole page would hand the user the
 * wrong topic's steps.
 */
internal object LexmarkTopicParser : ArticleParser {
    override val vendor = "lexmark"

    private val headingRe = Regex(
        "<h([23])[^>]*class=\"title-[23]-style\"[^>]*>(.*?)</h\\1>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    override fun title(html: String): String? =
        Regex("<h2[^>]*class=\"title-2-style\"[^>]*>(.*?)</h2>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.let { HtmlText.text(it.groupValues[1]).ifBlank { null } }

    override fun entries(html: String): List<DocEntry>? {
        val body = withoutTablesAndFigures(html)
        val headings = headingRe.findAll(body).toList()
        if (headings.isEmpty()) return null
        val out = ArrayList<DocEntry>()
        for ((i, h) in headings.withIndex()) {
            val label = HtmlText.text(h.groupValues[2])
            if (label.isBlank()) continue
            val from = h.range.last + 1
            val to = if (i + 1 < headings.size) headings[i + 1].range.first else body.length
            val section = body.substring(from, to)
            val ordered = orderedListLines(section)
            val lines = if (ordered.isNotEmpty()) ordered else proseLines(section).filter { it != label }
            out += DocEntry(label, "", listOf(DocCause(null, lines)))
        }
        return out.ifEmpty { null }
    }
}
