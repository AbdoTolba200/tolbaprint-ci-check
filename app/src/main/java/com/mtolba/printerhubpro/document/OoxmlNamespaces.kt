package com.mtolba.printerhubpro.document

/**
 * Namespace resolution for the OOXML parts this package reads with regexes.
 *
 * A namespace is identified by its URI, never by the prefix a writer chose: `<p:sldId>` and `<pre:sldId>` are the same
 * element when the part binds `pre` to the presentationml URI. Every reader in this package used to match the
 * conventional prefixes literally, so a legal deck that spelled them differently reported zero slides and drew nothing -
 * while the same file opened normally in every other tool. This is the one place that decides what a prefix means.
 *
 * The readers stay regex-over-text on purpose (no XML pull parser, testable on a plain JVM), so resolution is applied
 * the only way that keeps that shape: [canonical] rewrites the QNames a part declared onto the conventional spelling,
 * and every existing pattern keeps working. Only text between `<` and `>` is rewritten, so a slide whose own text
 * happens to contain `pre:` is never touched.
 */
internal object OoxmlNamespaces {
    const val PRESENTATION = "http://schemas.openxmlformats.org/presentationml/2006/main"
    const val DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main"
    const val RELATIONSHIPS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    /** The spelling the readers' patterns use. Not a namespace: just the prefix everything is normalised to. */
    private const val PRESENTATION_PREFIX = "p"
    private const val DRAWING_PREFIX = "a"
    private const val RELATIONSHIPS_PREFIX = "r"

    private val DECLARATION = Regex("""xmlns:([A-Za-z_][\w.\-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val TAG_BODY = Regex("<[^>]*>")

    /** How far into a part its root declarations can start. OOXML declares them on the root element. */
    private const val DECLARATION_WINDOW = 8192

    /** prefix -> URI, for every `xmlns:` declaration the part makes near its start. */
    fun declared(xml: String): Map<String, String> {
        val head = xml.substring(0, minOf(xml.length, DECLARATION_WINDOW))
        return DECLARATION.findAll(head).associate { match ->
            match.groupValues[1] to (match.groupValues[2].ifEmpty { match.groupValues[3] })
        }
    }

    /**
     * [xml] with the prefixes this part bound to the three namespaces this package reads rewritten to `p`, `a` and `r`.
     *
     * A part that never declares one of them keeps its spelling: an element cannot be in a namespace the part does not
     * declare, so there is nothing to resolve and the conventional prefix is left alone. That is also why the existing
     * fixtures, which declare placeholder URIs, keep working unchanged.
     */
    fun canonical(xml: String): String {
        val declared = declared(xml)
        if (declared.isEmpty()) return xml
        val rewrites = ArrayList<Pair<String, String>>(3)
        for ((canonical, uri) in listOf(
            PRESENTATION_PREFIX to PRESENTATION,
            DRAWING_PREFIX to DRAWING,
            RELATIONSHIPS_PREFIX to RELATIONSHIPS,
        )) {
            val bound = declared.entries.firstOrNull { it.value == uri }?.key ?: continue
            if (bound != canonical) rewrites += bound to canonical
        }
        if (rewrites.isEmpty()) return xml
        return TAG_BODY.replace(xml) { tag -> rewriteInTag(tag.value, rewrites) }
    }

    /** The part's text, UTF-8, with [canonical] applied. */
    fun text(bytes: ByteArray): String = canonical(bytes.toString(Charsets.UTF_8))

    /**
     * Rewrites [rewrites] inside one tag body, in two passes through placeholders: a part is free to bind `p` to the
     * drawingml URI and `a` to the presentationml one, and a single pass would then rewrite the same token twice.
     */
    private fun rewriteInTag(tag: String, rewrites: List<Pair<String, String>>): String {
        var out = tag
        val placeholders = ArrayList<String>(rewrites.size)
        for ((index, pair) in rewrites.withIndex()) {
            val placeholder = "\u0000$index\u0000"
            placeholders += placeholder
            out = out.replace(Regex("""(?<![\w:])${Regex.escape(pair.first)}:"""), placeholder)
        }
        for ((index, pair) in rewrites.withIndex()) {
            out = out.replace(placeholders[index], "${pair.second}:")
        }
        return out
    }
}
