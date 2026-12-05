package com.mtolba.printerhubpro.faults.web

/**
 * support.brother.com "Error and Maintenance Messages": a static three-column table (message, cause, action).
 * The message is in `<span class="msgph">`. Actions are `<li>` items or `<span class="ph">` sentences.
 */
internal object BrotherDocParser : VendorDocParser {
    override val vendor = "brother"

    private val li = Regex("<li\\b[^>]*>(.*?)</li>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ph = Regex("<span\\s[^>]*class=\"ph\"[^>]*>(.*?)</span>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    override fun parse(html: String): List<DocEntry>? {
        val entries = ArrayList<DocEntry>()
        for ((_, row) in HtmlText.elements(html, "tr")) {
            val cells = HtmlText.elements(row, "td")
            if (cells.size < 3) continue
            // The message cell sometimes repeats the message as explanatory paragraphs after it; the message is the first block.
            val label = HtmlText.blocks(cells[0].second).firstOrNull() ?: continue
            if (!cells[0].second.contains("msgph")) continue
            val cause = HtmlText.text(cells[1].second).ifEmpty { null }
            val action = cells[2].second
            val steps = li.findAll(action).map { HtmlText.text(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList()
                .ifEmpty { ph.findAll(action).map { HtmlText.text(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList() }
                .ifEmpty { listOf(HtmlText.text(action)).filter { it.isNotEmpty() } }
            entries += DocEntry(label, cause ?: "", listOf(DocCause(cause, steps)))
        }
        return entries.ifEmpty { null }
    }
}
