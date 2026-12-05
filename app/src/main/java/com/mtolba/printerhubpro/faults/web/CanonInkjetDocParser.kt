package com.mtolba.printerhubpro.faults.web

/**
 * ij.manual.canon "An Error Occurs": a static table with Error Code, Support Code, Cause and Action columns. Actions
 * are nested lists. A header line ending in ":" is joined to the first step under it, and lines that are only a
 * support code number (a link to another page) are dropped, because a number is not something to do.
 */
internal object CanonInkjetDocParser : VendorDocParser {
    override val vendor = "canon"

    private val codeOnly = Regex("^[0-9A-Za-z]{3,6}$")

    override fun parse(html: String): List<DocEntry>? {
        val table = HtmlText.elements(html, "table").firstOrNull { (_, body) -> HtmlText.text(body).contains("Error Code") && HtmlText.text(body).contains("Action") } ?: return null
        val entries = ArrayList<DocEntry>()
        for ((_, row) in HtmlText.elements(table.second, "tr")) {
            val cells = HtmlText.elements(row, "td")
            if (cells.size < 4) continue
            val label = HtmlText.text(cells[0].second)
            if (label.isEmpty()) continue
            val supportCodes = HtmlText.blocks(cells[1].second)
            val cause = HtmlText.blocks(cells[2].second).joinToString(" ").ifEmpty { null }
            val steps = steps(HtmlText.blocks(cells[3].second))
            entries += DocEntry(label, supportCodes.joinToString(" "), listOf(DocCause(cause, steps, codePageHref(cells[3].second))))
        }
        return entries.ifEmpty { null }
    }

    /** The first link to a support-code page in the action cell. That page, not this table, holds the steps for most codes. */
    private fun codePageHref(actionCell: String): String? =
        Regex("href=\"([^\"]*(?:/ERR/|err_)[^\"]*\\.html)\"", RegexOption.IGNORE_CASE)
            .find(actionCell)?.groupValues?.get(1)

    internal fun steps(blocks: List<String>): List<String> {
        val out = ArrayList<String>()
        var header: String? = null
        for (b in blocks) {
            when {
                b.endsWith(":") -> header = b
                codeOnly.matches(b) && b.any { it.isDigit() } -> Unit
                else -> { out += if (header != null) "$header $b" else b; header = null }
            }
        }
        return out
    }
}
