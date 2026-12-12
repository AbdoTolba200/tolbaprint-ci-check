package com.mtolba.printerhubpro.document

/**
 * Reads the geometry [SlideGeometry] describes out of a .pptx.
 *
 * Two things it deliberately does not do:
 *  - It does not decide slide order or hidden-ness; those come from [PptxSlideReader], so the two readers can
 *    never disagree about which slides exist.
 *  - It does not resolve pictures, theme colours, or placeholder geometry inherited from a slide layout. Each of
 *    those is recorded on the shape as a note, so the renderer knows the page is approximate there.
 *
 * The XML is read with regexes over the part text, the same way [PptxSlideReader] and the rest of this package
 * read OOXML. That is safe for the fixed, machine-written shape of a slide part and keeps this file testable on a
 * plain JVM, with no Android or XML pull parser in the way.
 */
internal object PptxSlideGeometryParser {

    private val SHAPE_START = Regex("""<p:(sp|pic|grpSp|graphicFrame|cxnSp)\b""")
    private val PARAGRAPH = Regex("""<a:p\b.*?</a:p>""", RegexOption.DOT_MATCHES_ALL)
    private val RUN = Regex("""<a:r\b.*?</a:r>""", RegexOption.DOT_MATCHES_ALL)
    private val TEXT = Regex("""<a:t\b[^>]*>([^<]*)</a:t>""")
    private val RUN_PROPS = Regex("""<a:rPr\b[^>]*>""")
    private val XFRM = Regex("""<a:xfrm\b[^>]*>.*?</a:xfrm>""", RegexOption.DOT_MATCHES_ALL)
    private val OFF = Regex("""<a:off\b[^>]*>""")
    private val EXT = Regex("""<a:ext\b[^>]*>""")
    private val SOLID_FILL = Regex("""<a:solidFill>\s*<a:srgbClr\b[^>]*>""")
    private val SRGB = Regex("""<a:srgbClr\b[^>]*>""")
    private val BLIP_EMBED = Regex("""<a:blip\b[^>]*r:embed="([^"]+)${'"'}""")
    private val SHAPE_NAME = Regex("""<p:cNvPr\b[^>]*name="([^"]*)${'"'}""")

    fun parse(bytes: ByteArray): SlideGeometry {
        val deck = when (val read = PptxSlideReader.read(bytes)) {
            is PptxRead.Failed -> return SlideGeometry.Failed(read.reason)
            is PptxRead.Deck -> read
        }
        val parts = OoxmlZip.readParts(bytes) { name ->
            name == "ppt/presentation.xml" ||
                (name.startsWith("ppt/slides/") && name.endsWith(".xml") && !name.contains("/_rels/"))
        } ?: return SlideGeometry.Failed("NOT_A_ZIP")

        val pres = parts["ppt/presentation.xml"]?.let { OoxmlNamespaces.text(it) }
            ?: return SlideGeometry.Failed("NO_PRESENTATION_PART")
        val sizeTag = Regex("""<p:sldSz\b[^>]*>""").find(pres)?.value
        val widthEmu = sizeTag?.let { OoxmlZip.attr(it, "cx")?.toIntOrNull() } ?: SlideGeometry.DEFAULT_WIDTH_EMU
        val heightEmu = sizeTag?.let { OoxmlZip.attr(it, "cy")?.toIntOrNull() } ?: SlideGeometry.DEFAULT_HEIGHT_EMU

        val slides = ArrayList<SlidePage>(deck.slides.size)
        for (info in deck.slides) {
            val xml = parts[info.partName]?.let { OoxmlNamespaces.text(it) }
                ?: return SlideGeometry.Failed("SLIDE_PART_MISSING")
            slides.add(SlidePage(info.number, info.partName, info.hidden, widthEmu, heightEmu, shapes(xml)))
        }
        return SlideGeometry.Deck(widthEmu, heightEmu, slides)
    }

    /** The shapes of one slide part, in document order. */
    private fun shapes(xml: String): List<SlideShape> {
        val open = Regex("""<p:spTree\b[^>]*>""").find(xml) ?: return emptyList()
        val body = xml.substring(open.range.last + 1, xml.lastIndexOf("</p:spTree>").coerceAtLeast(open.range.last + 1))
        val out = ArrayList<SlideShape>()
        var i = 0
        while (true) {
            val m = SHAPE_START.find(body, i) ?: break
            val tag = m.groupValues[1]
            val end = closeOf(body, m.range.first, tag)
            if (end < 0) break
            out.add(shape(tag, body.substring(m.range.first, end + 1)))
            i = end + 1
        }
        return out
    }

    /** Index of the matching close tag for the element of [tag] that opens at [start], counting nesting. */
    private fun closeOf(xml: String, start: Int, tag: String): Int {
        val open = Regex("""<p:${Regex.escape(tag)}\b""")
        val close = Regex("""</p:${Regex.escape(tag)}>""")
        var depth = 0
        var i = start
        while (i < xml.length) {
            val nextOpen = open.find(xml, i)
            val nextClose = close.find(xml, i)
            if (nextClose == null) return -1
            if (nextOpen != null && nextOpen.range.first < nextClose.range.first) {
                depth++
                i = nextOpen.range.last + 1
            } else {
                depth--
                if (depth == 0) return nextClose.range.last
                i = nextClose.range.last + 1
            }
        }
        return -1
    }

    private fun shape(tag: String, chunk: String): SlideShape {
        val name = SHAPE_NAME.find(chunk)?.groupValues?.get(1)
        val rect = rect(chunk)
        val paragraphs = paragraphs(chunk)
        return when (tag) {
            "pic" -> SlideShape.Picture(
                name = name,
                rect = rect,
                relId = BLIP_EMBED.find(chunk)?.groupValues?.get(1),
                notes = if (BLIP_EMBED.containsMatchIn(chunk)) emptyList() else listOf("picture with no relationship"),
            )
            "grpSp" -> SlideShape.Unmodelled(name, rect, "group shape", paragraphs)
            "graphicFrame" -> SlideShape.Unmodelled(name, rect, "table or chart frame", paragraphs)
            "cxnSp" -> SlideShape.Unmodelled(name, rect, "connector", paragraphs)
            else -> SlideShape.Text(name, rect, fillArgb(chunk), paragraphs, notesFor(chunk, rect))
        }
    }

    private fun rect(chunk: String): SlideRect {
        val xfrm = XFRM.find(chunk)?.value ?: return SlideRect.ZERO
        val off = OFF.find(xfrm)?.value
        val ext = EXT.find(xfrm)?.value
        return SlideRect(
            xEmu = off?.let { OoxmlZip.attr(it, "x")?.toIntOrNull() } ?: 0,
            yEmu = off?.let { OoxmlZip.attr(it, "y")?.toIntOrNull() } ?: 0,
            widthEmu = ext?.let { OoxmlZip.attr(it, "cx")?.toIntOrNull() } ?: 0,
            heightEmu = ext?.let { OoxmlZip.attr(it, "cy")?.toIntOrNull() } ?: 0,
        )
    }

    private fun fillArgb(chunk: String): Int? {
        val solid = SOLID_FILL.find(chunk) ?: return null
        val close = chunk.indexOf("</a:solidFill>", solid.range.first)
        val window = chunk.substring(solid.range.first, if (close < 0) chunk.length else close)
        val clr = SRGB.find(window)?.value ?: return null
        val hex = OoxmlZip.attr(clr, "val") ?: return null
        if (hex.length != 6) return null
        return (0xFF shl 24) or hex.toInt(16)
    }

    /** What the model did not get from this shape, in words. Empty means it understood the shape. */
    private fun notesFor(chunk: String, rect: SlideRect): List<String> {
        val notes = ArrayList<String>(2)
        if (rect == SlideRect.ZERO) notes.add("no explicit geometry, inherited from the layout")
        if (chunk.contains("<a:gradFill")) notes.add("gradient fill")
        if (chunk.contains("<a:pattFill")) notes.add("pattern fill")
        if (chunk.contains("<a:blipFill")) notes.add("picture fill")
        if (chunk.contains("<a:schemeClr")) notes.add("theme colour")
        if (Regex("""<a:ln\b[^>]*>(?:(?!</a:ln>).)*<a:(solidFill|gradFill)""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(chunk)) {
            notes.add("outline")
        }
        if (Regex("""<a:effectLst\s*>\s*<""").containsMatchIn(chunk)) notes.add("effects")
        if (chunk.contains("<a:br")) notes.add("line break")
        if (chunk.contains("<a:tbl")) notes.add("table")
        return notes
    }

    private fun paragraphs(chunk: String): List<SlideParagraph> =
        PARAGRAPH.findAll(chunk).map { m ->
            val p = m.value
            val align = when (Regex("""<a:pPr\b[^>]*algn="(\w+)${'"'}""").find(p)?.groupValues?.get(1)) {
                "ctr" -> SlideAlign.CENTER
                "r" -> SlideAlign.RIGHT
                "just" -> SlideAlign.JUSTIFY
                "l", null -> SlideAlign.LEFT
                else -> SlideAlign.UNKNOWN
            }
            SlideParagraph(align, runs(p))
        }.toList()

    private fun runs(paragraph: String): List<SlideRun> =
        RUN.findAll(paragraph).mapNotNull { m ->
            val r = m.value
            val text = TEXT.find(r)?.groupValues?.get(1) ?: return@mapNotNull null
            val props = RUN_PROPS.find(r)?.value
            val sizePt = props?.let { OoxmlZip.attr(it, "sz")?.toFloatOrNull()?.div(100f) }
            SlideRun(text, sizePt, fillArgb(r))
        }.toList()
}
