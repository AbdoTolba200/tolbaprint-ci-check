package com.mtolba.printerhubpro.faults.web

/**
 * Xerox's support site publishes one knowledge-base article per procedure (KB0229465 and so on). The page is rendered
 * by the site's own framework, so its class names change with every deploy; the parser therefore reads only what
 * stays: the `<main>` region, its `<h1>`, the "Product support for" list, and the ordered lists.
 *
 * The product list is read because an article that does not name this machine is not an answer for it. A page that
 * names no product at all is left to the caller to judge.
 */
internal object XeroxKbParser : ArticleParser {
    override val vendor = "xerox"

    override fun title(html: String): String? =
        Regex("<h1[^>]*>(.*?)</h1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.let { HtmlText.text(it.groupValues[1]).ifBlank { null } }

    override fun products(html: String): List<String> {
        val dt = Regex("<dt[^>]*>(.*?)</dt>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html)
            .firstOrNull { HtmlText.text(it.groupValues[1]).startsWith("product support for", true) }
            ?: return emptyList()
        val dd = Regex("<dd[^>]*>(.*?)</dd>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html, dt.range.last + 1) ?: return emptyList()
        return HtmlText.text(dd.groupValues[1]).split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    override fun entries(html: String): List<DocEntry>? {
        val title = title(html) ?: return null
        val body = withoutTablesAndFigures(mainRegion(html))
        val steps = orderedListLines(body)
        // An article that only points at other articles has no step of its own. That is a real answer, not a parse
        // failure, so the page is reported with no steps rather than as unreachable.
        return listOf(DocEntry(title, "", listOf(DocCause(null, steps))))
    }

    /** The article body, when the page marks it; otherwise the whole page, which the step rules still handle. */
    private fun mainRegion(html: String): String {
        val start = Regex("<main\\b[^>]*>", RegexOption.IGNORE_CASE).find(html) ?: return html
        val end = html.lastIndexOf("</main>")
        if (end <= start.range.last) return html
        return html.substring(start.range.last + 1, end)
    }
}
