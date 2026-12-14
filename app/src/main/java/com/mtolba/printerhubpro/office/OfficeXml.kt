package com.mtolba.printerhubpro.office

/**
 * The well-formedness gate every part passes before a reader is allowed to interpret it.
 *
 * Why this exists: a scanner that stops at a broken part hands the reader a shorter document that
 * looks complete. A Word file cut off after its third paragraph would print three paragraphs and
 * look finished, which is the worst kind of wrong: nothing on the page says anything is missing. So
 * a part is walked once here, with nothing but a stack of element names, and a part that is
 * truncated, closed by a tag that does not match, or carries two roots is refused by name.
 *
 * This is not a validating parser and does not try to be one. It answers exactly one question, "is
 * this part structurally whole", because that is the question a print depends on.
 *
 * On using a platform parser instead: Android ships a pull parser, but the JVM unit tests here have
 * no pull-parser implementation on the classpath at all (no xmlpull or kxml dependency in
 * app/build.gradle), so a parser-based reader could only be tested on a device. The scanner is used
 * with this gate in front of it, and the refusal codes below are what the tests pin.
 */
internal object OfficeXml {

    /** Null when [xml] is structurally whole, otherwise the first problem found. */
    fun firstProblem(xml: String): String? {
        val tags = XmlTags(xml)
        val open = ArrayDeque<String>()
        var roots = 0
        while (true) {
            val tag = tags.next() ?: break
            tags.malformed?.let { return it }
            if (tag.closing) {
                if (open.isEmpty()) {
                    return "closing </${tag.local}> with nothing open"
                }
                if (open.last() != tag.local) {
                    return "closing </${tag.local}> does not match <${open.last()}>"
                }
                open.removeLast()
                if (open.isEmpty()) roots++
            } else if (tag.selfClosing) {
                if (open.isEmpty()) {
                    roots++
                    if (roots > 1) return "more than one root element"
                }
            } else {
                if (open.isEmpty() && roots > 0) return "more than one root element"
                open.addLast(tag.local)
            }
        }
        tags.malformed?.let { return it }
        if (open.isNotEmpty()) return "unclosed <${open.last()}>"
        if (roots == 0) return "no root element"
        return null
    }
}
