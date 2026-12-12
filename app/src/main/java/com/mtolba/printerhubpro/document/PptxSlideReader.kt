package com.mtolba.printerhubpro.document

data class SlideInfo(
    /** 1-based position in the presentation order, which is not always the file-name order. */
    val number: Int,
    val partName: String,
    val hidden: Boolean,
    /** First text found on the slide, when there is any. Not a verified title. */
    val firstText: String?
)

sealed class PptxRead {
    data class Deck(val slides: List<SlideInfo>) : PptxRead()
    data class Failed(val reason: String) : PptxRead()
}

/**
 * Spec 8.37: slide list for the preview and for choosing slides. It reads structure only. It does not
 * draw a slide, so a slide thumbnail still needs the conversion engine; this only says which slides exist,
 * in which order, and which are hidden.
 */
object PptxSlideReader {
    fun read(bytes: ByteArray): PptxRead {
        val parts = OoxmlZip.readParts(bytes) { n ->
            n == "ppt/presentation.xml" || n == "ppt/_rels/presentation.xml.rels" ||
                (n.startsWith("ppt/slides/slide") && n.endsWith(".xml"))
        } ?: return PptxRead.Failed("NOT_A_ZIP")
        // Resolved, not assumed: the prefixes are whatever this part bound to the presentationml and drawingml URIs.
        val pres = parts["ppt/presentation.xml"]?.let { OoxmlNamespaces.text(it) }
            ?: return PptxRead.Failed("NO_PRESENTATION_PART")
        val rels = parts["ppt/_rels/presentation.xml.rels"]?.toString(Charsets.UTF_8) ?: return PptxRead.Failed("NO_RELATIONSHIPS")

        val targets = HashMap<String, String>()
        Regex("<Relationship\\b[^>]*>").findAll(rels).forEach { m ->
            val id = OoxmlZip.attr(m.value, "Id")
            val target = OoxmlZip.attr(m.value, "Target")
            if (id != null && target != null) targets[id] = target
        }
        val order = Regex("<p:sldId\\b[^>]*>").findAll(pres).mapNotNull {
            Regex("""r:id\s*=\s*"([^"]*)"""").find(it.value)?.groupValues?.get(1)
        }.toList()
        if (order.isEmpty()) return PptxRead.Failed("NO_SLIDES")

        val slides = ArrayList<SlideInfo>()
        for ((i, rid) in order.withIndex()) {
            val target = targets[rid] ?: return PptxRead.Failed("SLIDE_TARGET_MISSING")
            val part = if (target.startsWith("/")) target.removePrefix("/") else "ppt/" + target.removePrefix("./")
            val xml = parts[part]?.let { OoxmlNamespaces.text(it) } ?: return PptxRead.Failed("SLIDE_PART_MISSING")
            val root = Regex("<p:sld\\b[^>]*>").find(xml)?.value.orEmpty()
            val hidden = OoxmlZip.attr(root, "show") == "0"
            val text = Regex("<a:t>([^<]*)</a:t>").find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            slides += SlideInfo(i + 1, part, hidden, text)
        }
        return PptxRead.Deck(slides)
    }
}
