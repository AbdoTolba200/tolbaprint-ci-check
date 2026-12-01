package com.mtolba.printerhubpro.printing

import java.util.Locale

/**
 * Phase 52b2: decides at SELECTION time whether a file the app received (share
 * sheet, "open with", picker) can be printed, so an unsupported format is named
 * to the user immediately instead of failing later with a generic error.
 * Mirrors what the print pipeline really does: PDF, PNG/JPEG/WEBP images, plain
 * text, and DOCX (text only, formatting lost). Everything else is refused.
 */
object SourceFormatPolicy {
    enum class Status { PRINTABLE, PRINTABLE_TEXT_ONLY, UNSUPPORTED }

    data class Verdict(
        val status: Status,
        /** Arabic name of the format, for messages (e.g. "صورة HEIC"). */
        val label: String,
        /** Honest limitation shown with a printable verdict; empty when none. */
        val note: String = ""
    )

    private val undecodableImages = mapOf(
        "heic" to "صورة HEIC", "heif" to "صورة HEIF", "svg" to "صورة SVG",
        "tif" to "صورة TIFF", "tiff" to "صورة TIFF", "avif" to "صورة AVIF"
    )
    private val otherUnsupported = mapOf(
        "doc" to "مستند Word القديم (DOC)",
        "zip" to "ملف مضغوط (ZIP)", "rar" to "ملف مضغوط (RAR)", "7z" to "ملف مضغوط (7Z)",
        "html" to "صفحة ويب (HTML)", "htm" to "صفحة ويب (HTML)",
        "csv" to "ملف جدول (CSV)", "epub" to "كتاب إلكتروني (EPUB)", "apk" to "حزمة تطبيق (APK)",
        "mp3" to "ملف صوت (MP3)", "mp4" to "ملف فيديو (MP4)"
    )

    fun extensionOf(fileName: String): String {
        val token = fileName.trim().lowercase(Locale.US)
        val dot = token.lastIndexOf('.')
        return if (dot < 0 || dot == token.length - 1) "" else token.substring(dot + 1)
    }

    fun classify(fileName: String, mimeType: String): Verdict {
        val ext = extensionOf(fileName)
        val mime = mimeType.trim().lowercase(Locale.US)
        undecodableImages[ext]?.let { return Verdict(Status.UNSUPPORTED, it) }
        if (mime in setOf("image/heic", "image/heif", "image/svg+xml", "image/tiff", "image/avif")) {
            return Verdict(Status.UNSUPPORTED, "صورة ${mime.substringAfter('/').substringBefore('+').uppercase(Locale.US)}")
        }
        if (mime.contains("pdf") || ext == "pdf") return Verdict(Status.PRINTABLE, "PDF")
        if (mime.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp")) {
            return Verdict(Status.PRINTABLE, "صورة")
        }
        if (mime.contains("wordprocessingml.document") || ext == "docx") {
            return Verdict(
                Status.PRINTABLE_TEXT_ONLY,
                "مستند Word (DOCX)",
                "يُطبع النص فقط بدون التنسيق أو الصور."
            )
        }
        if (mime == "text/plain" || ext == "txt") {
            return Verdict(Status.PRINTABLE_TEXT_ONLY, "نص عادي (TXT)", "يُطبع كنص عادي بدون تنسيق.")
        }
        UnsupportedOfficeFormat.parse(fileName)?.let { return Verdict(Status.UNSUPPORTED, it.arabicLabel) }
        otherUnsupported[ext]?.let { return Verdict(Status.UNSUPPORTED, it) }
        val label = when {
            ext.isNotEmpty() -> "ملف بصيغة ${ext.uppercase(Locale.US)}"
            mime.isNotEmpty() && mime != "application/octet-stream" -> "ملف من نوع $mime"
            else -> "ملف بصيغة غير معروفة"
        }
        return Verdict(Status.UNSUPPORTED, label)
    }
}
