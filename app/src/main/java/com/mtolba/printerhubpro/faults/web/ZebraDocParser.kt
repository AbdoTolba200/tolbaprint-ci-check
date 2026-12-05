package com.mtolba.printerhubpro.faults.web

/**
 * docs.zebra.com "Resolve Alerts and Errors": one table, alert in the first column, causes and remedies in the second.
 * An alert cell with a rowspan owns the next rows too; those rows have a single cell and are further causes of the
 * same alert. Paragraphs are `<div class="p">` blocks and they nest, so they are read with a balanced scan. The alert
 * cell's first paragraph is the alert's name when the page prints one, otherwise a description of the alert.
 */
internal object ZebraDocParser : VendorDocParser {
    override val vendor = "zebra"

    private val rowspan = Regex("rowspan=\"(\\d+)\"", RegexOption.IGNORE_CASE)

    override fun parse(html: String): List<DocEntry>? {
        val table = HtmlText.elements(html, "table").firstOrNull { (_, b) -> HtmlText.text(b).contains("Possible Cause") } ?: return null
        val entries = ArrayList<DocEntry>()
        var currentLabel: String? = null
        var currentDetail = ""
        var currentCauses = ArrayList<DocCause>()
        var pending = 0
        fun flush() {
            val l = currentLabel
            if (l != null && currentCauses.isNotEmpty()) entries += DocEntry(l, currentDetail, currentCauses.toList())
            currentLabel = null; currentCauses = ArrayList()
        }
        val rows = Regex("<tr\\s[^>]*class=\"row\"[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(table.second).map { it.groupValues[1] }
        for (row in rows) {
            val cells = Regex("<td\\s[^>]*class=\"entry[^\"]*\"([^>]*)>(.*?)</td>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(row).map { it.groupValues[1] to it.groupValues[2] }.toList()
            if (cells.isEmpty()) continue
            if (cells.size >= 2) {
                flush()
                val paras = paragraphs(cells[0].second)
                currentLabel = paras.firstOrNull() ?: continue
                currentDetail = paras.drop(1).joinToString(" ")
                pending = (rowspan.find(cells[0].first)?.groupValues?.get(1)?.toIntOrNull() ?: 1) - 1
                currentCauses += cause(cells[1].second)
            } else if (currentLabel != null) {
                currentCauses += cause(cells[0].second)
                if (pending > 0) pending--
            }
        }
        flush()
        return entries.ifEmpty { null }
    }

    private fun paragraphs(cell: String): List<String> {
        val ps = HtmlText.classDivs(cell, "p").map { HtmlText.text(it) }.filter { it.isNotEmpty() }
        return ps.ifEmpty { listOf(HtmlText.text(cell)).filter { it.isNotEmpty() } }
    }

    /**
     * Each cause row is a paragraph that names the cause followed by the remedy. The first paragraph is the cause and
     * the rest are steps; a row with a single paragraph keeps it as the step too, because in those rows the sentence
     * carries the action ("Load media and close the printer cover") and dropping it would leave nothing to do.
     */
    private fun cause(cell: String): DocCause {
        val paras = paragraphs(cell)
        if (paras.isEmpty()) return DocCause(null, emptyList())
        if (paras.size == 1) return DocCause(paras[0], paras)
        return DocCause(paras[0], paras.drop(1))
    }
}
