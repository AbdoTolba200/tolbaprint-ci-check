package com.mtolba.printerhubpro.faults.web

/**
 * A Canon support-code page ("1300"): a Cause section and a "What to Do" section. The error-code table only links
 * here, so without this hop most Canon codes would have no step at all.
 *
 * The What to Do section carries movies, notes and cross-links around the steps. Movies, note blocks and link lists
 * are removed before reading, because "Watch the movie" and "Note" are not things the user does, and the remaining
 * paragraphs and list items are read in document order.
 */
internal object CanonCodePageParser : VendorDocParser {
    override val vendor = "canon"

    private const val MAX_STEPS = 12

    override fun parse(html: String): List<DocEntry>? {
        val sections = HtmlText.classRanges(html, "div", "section").map { html.substring(it) }
        if (sections.isEmpty()) return null
        val cause = sections.firstOrNull { s -> heading(s)?.startsWith("cause", true) == true }
            ?.let { HtmlText.blocks(it).drop(1).joinToString(" ").ifEmpty { null } }
        val what = sections.firstOrNull { s -> heading(s)?.startsWith("what to do", true) == true }
            ?: sections.firstOrNull { s -> heading(s)?.startsWith("action", true) == true }
            ?: return null
        val steps = steps(what)
        if (steps.isEmpty() && cause == null) return null
        return listOf(DocEntry("", cause ?: "", listOf(DocCause(cause, steps))))
    }

    private fun heading(section: String): String? =
        Regex("<h2[^>]*>(.*?)</h2>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(section)?.let { HtmlText.text(it.groupValues[1]) }

    internal fun steps(section: String): List<String> {
        var body = section
        val drop = ArrayList<IntRange>()
        drop += HtmlText.classRanges(body, "div", "figure")
        drop += HtmlText.classRanges(body, "ul", "note_list")
        drop += HtmlText.classRanges(body, "p", "note")
        drop += HtmlText.classRanges(body, "ul", "important_list")
        drop += HtmlText.classRanges(body, "p", "important")
        drop += HtmlText.classRanges(body, "ul", "link_list")
        // Overlapping ranges (a link list inside a note list) are merged first: removing them one at a time would cut
        // at stale offsets and leave half a sentence behind.
        for (r in mergeRanges(drop).sortedByDescending { it.first }) {
            if (r.last < body.length) body = body.removeRange(r)
        }
        val out = ArrayList<String>()
        for (raw in HtmlText.blocks(body)) {
            val b = raw.removePrefix("What to Do ").removePrefix("What to do ").trim()
            if (b.length < 4) continue
            if (b.equals("note", true) || b.equals("important", true) || b.equals("what to do", true)) continue
            if (b.startsWith("watch the movie", true)) continue
            // A fragment left behind by a dropped block starts mid-sentence, in lower case. It is not a step.
            if (!(b[0].isUpperCase() || b[0].isDigit())) continue
            if (out.lastOrNull() == b) continue
            out += b
            if (out.size == MAX_STEPS) break
        }
        return out
    }
}
