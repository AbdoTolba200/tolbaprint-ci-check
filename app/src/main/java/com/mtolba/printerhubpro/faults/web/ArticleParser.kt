package com.mtolba.printerhubpro.faults.web

/**
 * Reads one vendor article that carries the steps for a fault, into the sections the article is written in.
 *
 * Two vendors publish faults this way: Lexmark's HTML user guide has one page per topic (and some pages hold several
 * topics under their own headings), and Xerox's support site has one knowledge-base article per procedure. Neither
 * page is a table of codes, so the fault is matched to its article, and then to its section, by an exact key
 * registered in [VendorDocs]. Nothing here picks a nearby article or a nearby section.
 */
internal interface ArticleParser {
    val vendor: String

    /**
     * The article's sections in document order: the heading as the label, and that section's lines as steps, with the
     * page's warning and note lines kept as their own lines. Null when the page is not an article this parser reads.
     */
    fun entries(html: String): List<DocEntry>?

    /** The products the article says it covers. Empty when the page does not say, which the caller treats as "not stated". */
    fun products(html: String): List<String> = emptyList()

    /** The article's own title, used to tell the user where the steps came from. */
    fun title(html: String): String? = null
}

/** Which article answers a fault, and which section of it when the page holds more than one topic. */
internal data class ArticleRef(val url: String, val section: String? = null)

/** Removes the label a vendor prints in front of a note or a warning, so the sentence behind it can be read on its own. */
internal fun stripStepLabel(text: String): String =
    Regex("^(note|warning|caution|important|danger)\\b[^:]{0,60}:\\s*", RegexOption.IGNORE_CASE).replace(text, "").trim()

/** Drops tables, figures and navigation: they carry region codes, pictures and menu links, not steps. */
internal fun withoutTablesAndFigures(html: String): String {
    var out = html
    for (tag in listOf("table", "figure", "nav", "script", "style")) {
        val re = Regex("<$tag\\b[^>]*>.*?</$tag\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        out = re.replace(out, " ")
    }
    return out
}

/** The text of every `<li>` in the first ordered list(s) of [html], each item's own lines kept apart. */
internal fun orderedListLines(html: String): List<String> =
    HtmlText.elements(html, "ol")
        .flatMap { (_, inner) -> HtmlText.elements(inner, "li") }
        .flatMap { (_, li) -> HtmlText.blocks(li) }
        .map { stripStepLabel(it) }
        .filter { it.isNotBlank() }

/** Paragraphs and bullet items, in document order, for the pages that are prose rather than a numbered procedure. */
internal fun proseLines(html: String): List<String> {
    val paragraphs = Regex("<p[^>]*>(.*?)</p>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        .findAll(html).map { HtmlText.text(it.groupValues[1]) }
    val bullets = HtmlText.elements(html, "ul")
        .flatMap { (_, inner) -> HtmlText.elements(inner, "li") }
        .map { (_, li) -> HtmlText.text(li) }
    return (paragraphs + bullets).map { stripStepLabel(it) }.filter { it.isNotBlank() }.toList()
}
