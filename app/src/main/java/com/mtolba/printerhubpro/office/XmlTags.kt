package com.mtolba.printerhubpro.office

/**
 * A tag scanner for the parts of an Office package, written instead of configured.
 *
 * It understands exactly four things: an element with attributes, a closing element, a
 * self-closing element, and the text between them. It skips a prolog and a comment, and it treats
 * CDATA as text. It does not understand a DOCTYPE, so a document type declaration is skipped
 * without ever being acted on, and there is no entity resolver to point at a file or a URL. The
 * only entities it decodes are the five XML ones and numeric character references.
 *
 * A real parser would be less code and more risk: every Android XML pull parser has to be told not
 * to process external entities, and the setting is easy to lose in a refactor. Here the capability
 * does not exist.
 */
internal class XmlTags(private val xml: String) {

    data class Tag(
        val name: String,
        val attrs: Map<String, String>,
        val closing: Boolean,
        val selfClosing: Boolean
    ) {
        /** The element name without its namespace prefix, so `w:p` is `p`. */
        val local: String get() = name.substringAfterLast(':')

        fun attr(localName: String): String? {
            for ((key, value) in attrs) {
                if (key == localName || key.substringAfterLast(':') == localName) return value
            }
            return null
        }

        fun attrInt(localName: String): Int? = attr(localName)?.trim()?.toIntOrNull()
    }

    /** The text between the previous tag and the tag [next] just returned. */
    var text: String = ""
        private set

    /**
     * The first structural problem this scanner hit, or null. A scanner that stops quietly at a
     * broken part would hand the reader a shorter document that looks complete, so every place the
     * scan cannot continue says why here.
     */
    var malformed: String? = null
        private set

    private var pos = 0

    fun next(): Tag? {
        var pending: String? = null
        while (pos < xml.length) {
            val lt = xml.indexOf('<', pos)
            if (lt < 0) {
                text = unescape(xml.substring(pos))
                pos = xml.length
                return null
            }
            if (lt > pos) {
                pending = (pending ?: "") + unescape(xml.substring(pos, lt))
                pos = lt
            }
            if (xml.startsWith("<?", pos)) {
                val end = xml.indexOf("?>", pos)
                if (end < 0) {
                    malformed = "unterminated processing instruction"
                    return null
                }
                pos = end + 2
                continue
            }
            if (xml.startsWith("<!--", pos)) {
                val end = xml.indexOf("-->", pos)
                if (end < 0) {
                    malformed = "unterminated comment"
                    return null
                }
                pos = end + 3
                continue
            }
            if (xml.startsWith("<![CDATA[", pos)) {
                val end = xml.indexOf("]]>", pos)
                if (end < 0) {
                    malformed = "unterminated CDATA section"
                    return null
                }
                pending = (pending ?: "") + xml.substring(pos + 9, end)
                pos = end + 3
                continue
            }
            if (xml.startsWith("<!", pos)) {
                val end = xml.indexOf('>', pos)
                if (end < 0) {
                    malformed = "unterminated declaration"
                    return null
                }
                pos = end + 1
                continue
            }
            val gt = findTagEnd(pos)
            if (gt < 0) {
                malformed = "unterminated tag"
                return null
            }
            val raw = xml.substring(pos + 1, gt)
            pos = gt + 1
            val tag = parse(raw) ?: continue
            text = pending ?: ""
            return tag
        }
        text = pending ?: ""
        return null
    }

    private fun findTagEnd(start: Int): Int {
        var i = start + 1
        var quote = 0.toChar()
        while (i < xml.length) {
            val c = xml[i]
            when {
                quote != 0.toChar() -> if (c == quote) quote = 0.toChar()
                c == '"' || c == '\'' -> quote = c
                c == '>' -> return i
            }
            i++
        }
        return -1
    }

    private fun parse(raw: String): Tag? {
        var body = raw
        val closing = body.startsWith("/")
        if (closing) body = body.substring(1)
        val selfClosing = body.endsWith("/")
        if (selfClosing) body = body.dropLast(1)
        body = body.trim()
        if (body.isEmpty()) return null
        var i = 0
        while (i < body.length && !body[i].isWhitespace()) i++
        val name = body.substring(0, i)
        val attrs = LinkedHashMap<String, String>()
        while (i < body.length) {
            while (i < body.length && body[i].isWhitespace()) i++
            val start = i
            while (i < body.length && body[i] != '=' && !body[i].isWhitespace()) i++
            if (i == start) break
            val key = body.substring(start, i)
            while (i < body.length && body[i].isWhitespace()) i++
            if (i >= body.length || body[i] != '=') {
                attrs[key] = ""
                continue
            }
            i++
            while (i < body.length && body[i].isWhitespace()) i++
            if (i >= body.length) break
            val quote = body[i]
            if (quote == '"' || quote == '\'') {
                i++
                val end = body.indexOf(quote, i)
                if (end < 0) break
                attrs[key] = unescape(body.substring(i, end))
                i = end + 1
            } else {
                val start2 = i
                while (i < body.length && !body[i].isWhitespace()) i++
                attrs[key] = unescape(body.substring(start2, i))
            }
        }
        return Tag(name, attrs, closing, selfClosing)
    }

    companion object {
        fun unescape(raw: String): String {
            if (raw.indexOf('&') < 0) return raw
            val out = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c != '&') {
                    out.append(c)
                    i++
                    continue
                }
                val semi = raw.indexOf(';', i)
                if (semi < 0 || semi - i > 10) {
                    out.append(c)
                    i++
                    continue
                }
                val entity = raw.substring(i + 1, semi)
                val decoded = when {
                    entity == "amp" -> "&"
                    entity == "lt" -> "<"
                    entity == "gt" -> ">"
                    entity == "quot" -> "\""
                    entity == "apos" -> "'"
                    entity.startsWith("#x") || entity.startsWith("#X") ->
                        entity.drop(2).toIntOrNull(16)?.let { codePoint(it) }
                    entity.startsWith("#") -> entity.drop(1).toIntOrNull()?.let { codePoint(it) }
                    else -> null
                }
                if (decoded == null) {
                    out.append(c)
                    i++
                } else {
                    out.append(decoded)
                    i = semi + 1
                }
            }
            return out.toString()
        }

        private fun codePoint(value: Int): String? =
            if (value in 1..0x10FFFF) String(Character.toChars(value)) else null
    }
}
