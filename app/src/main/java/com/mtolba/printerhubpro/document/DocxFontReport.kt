package com.mtolba.printerhubpro.document

data class FontReport(
    /** Fonts the text asks for. */
    val used: Set<String>,
    /** Fonts the file carries inside itself. */
    val embedded: Set<String>,
    /** Used fonts that are neither embedded nor in the supplied available list. */
    val unavailable: Set<String>
) {
    /** True only when every used font is either embedded or known to be available. */
    val preservable: Boolean get() = unavailable.isEmpty()
}

sealed class DocxFonts {
    data class Ok(val report: FontReport) : DocxFonts()
    data class Failed(val reason: String) : DocxFonts()
}

/**
 * Spec 8.25: which fonts a Word file needs, and which of them it cannot be sure to keep.
 * [available] is the fonts the converter can really draw with, supplied by the caller. When it is not
 * supplied, nothing is called preservable: the report lists the fonts and leaves every one unconfirmed.
 */
object DocxFontReport {
    fun read(bytes: ByteArray, available: Set<String>? = null): DocxFonts {
        val parts = OoxmlZip.readParts(bytes) { it == "word/document.xml" || it == "word/fontTable.xml" || it == "word/styles.xml" }
            ?: return DocxFonts.Failed("NOT_A_ZIP")
        if (parts["word/document.xml"] == null) return DocxFonts.Failed("NO_DOCUMENT_PART")
        val used = LinkedHashSet<String>()
        for (name in listOf("word/document.xml", "word/styles.xml")) {
            val xml = parts[name]?.toString(Charsets.UTF_8) ?: continue
            Regex("<w:rFonts\\b[^>]*>").findAll(xml).forEach { m ->
                for (a in listOf("ascii", "hAnsi", "cs", "eastAsia")) {
                    OoxmlZip.attr(m.value, a)?.takeIf { it.isNotBlank() }?.let { used += it }
                }
            }
        }
        val embedded = LinkedHashSet<String>()
        parts["word/fontTable.xml"]?.toString(Charsets.UTF_8)?.let { table ->
            Regex("<w:font\\b[^>]*>(.*?)</w:font>", RegexOption.DOT_MATCHES_ALL).findAll(table).forEach { f ->
                val name = OoxmlZip.attr(f.value.substringBefore(">") + ">", "name")
                if (name != null && Regex("<w:embed(Regular|Bold|Italic|BoldItalic)\\b").containsMatchIn(f.value)) embedded += name
            }
        }
        val unavailable = used.filter { it !in embedded && (available == null || it !in available) }.toSet()
        return DocxFonts.Ok(FontReport(used, embedded, unavailable))
    }
}
