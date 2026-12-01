package com.mtolba.printerhubpro.brain

import java.util.Locale

/**
 * The document's format, from a file name, a MIME type, or the short hint the app sends ("pdf",
 * "jpg"). Pure: no Android, no model, no network.
 *
 * Used in two places: the document hints a suggestion is made for, and the file that was really
 * submitted (so print history records the kind of the file the user printed, not the kind of the
 * last suggestion). Only the format leaves this object, never the name.
 */
object FileKindReader {
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "bmp", "gif")

    /**
     * The format of a submitted file. The name's extension wins (it is what the engine will send);
     * the MIME type is the fallback when the name has no usable extension.
     */
    fun formatOf(name: String?, mimeType: String?): FileFormat {
        val byName = formatOfToken(extensionOf(name))
        if (byName != FileFormat.OTHER) return byName
        return formatOfToken(mimeType)
    }

    /** The lowercase extension without the dot, or "" when the name has none. */
    fun extensionOf(name: String?): String {
        val trimmed = name?.trim() ?: return ""
        if (trimmed.isEmpty()) return ""
        val leaf = trimmed.substringAfterLast('/').substringAfterLast('\\')
        val dot = leaf.lastIndexOf('.')
        if (dot <= 0 || dot == leaf.length - 1) return ""
        return leaf.substring(dot + 1).lowercase(Locale.ROOT).take(10)
    }

    /**
     * [raw] is a short extension ("pdf"), a MIME type ("application/pdf") or a hint the app sent.
     * Unknown or empty input is [FileFormat.OTHER].
     */
    fun formatOfToken(raw: String?): FileFormat {
        val f = raw?.trim()?.lowercase(Locale.ROOT)?.take(120) ?: return FileFormat.OTHER
        if (f.isEmpty()) return FileFormat.OTHER
        val bare = f.substringAfterLast('/')
        return when {
            bare == "pdf" -> FileFormat.PDF
            bare in IMAGE_EXT || f.startsWith("image/") -> FileFormat.IMAGE
            bare == "doc" || bare == "docx" || bare == "msword" || f.contains("wordprocessingml") -> FileFormat.DOCX
            bare == "xls" || bare == "xlsx" || bare == "vnd.ms-excel" || f.contains("spreadsheetml") -> FileFormat.XLSX
            bare == "ppt" || bare == "pptx" || bare == "vnd.ms-powerpoint" || f.contains("presentationml") -> FileFormat.PPTX
            bare == "txt" || bare == "text" || f == "plain" || f == "text/plain" -> FileFormat.TEXT
            else -> FileFormat.OTHER
        }
    }
}
