package com.mtolba.printerhubpro.ocr

/** A rectangle inside the photo, as fractions 0..1 of its width and height. */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val valid: Boolean
        get() = left >= 0f && top >= 0f && right <= 1f && bottom <= 1f && right > left && bottom > top
    val area: Float get() = (right - left) * (bottom - top)
}

data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Spec 52.1: OCR runs on the printer screen only, so the crop comes before the read. */
object ScreenCrop {
    /** A crop smaller than this share of the photo cannot hold a readable screen. */
    const val MIN_AREA = 0.02f

    /** Null when there is no usable crop: the caller must ask for one, never read the whole frame. */
    fun toPixels(width: Int, height: Int, rect: NormRect?): PixelRect? {
        if (rect == null || !rect.valid || rect.area < MIN_AREA || width <= 0 || height <= 0) return null
        return PixelRect(
            (rect.left * width).toInt(),
            (rect.top * height).toInt(),
            (rect.right * width).toInt().coerceAtMost(width),
            (rect.bottom * height).toInt().coerceAtMost(height)
        )
    }
}

/** What the OCR engine returned for the cropped area. [cropped] says the crop really was applied. */
data class OcrRead(val text: String, val meanConfidence: Float?, val cropped: Boolean)

data class ErrorCodeEntry(
    val vendor: String,
    val pattern: Regex,
    val explanationAr: String,
    val nextStepAr: String,
    /** The automatic diagnostic kind this message corresponds to, when there is one. */
    val diagnosticKind: String? = null
)

/** Per-vendor table. Entries are data: [DEFAULT] is a small seed and is checked against vendor docs by a person. */
class ErrorCodeTable(private val entries: List<ErrorCodeEntry>) {
    fun find(vendor: String?, text: String): ErrorCodeEntry? {
        if (vendor.isNullOrBlank()) return null
        return entries.firstOrNull { it.vendor.equals(vendor.trim(), ignoreCase = true) && it.pattern.containsMatchIn(text) }
    }

    companion object {
        val DEFAULT = ErrorCodeTable(
            listOf(
                ErrorCodeEntry(
                    "HP", Regex("""\b13\.\d{1,2}(\.\d{1,2})?\b"""),
                    "انحشار ورق في مسار الطباعة.",
                    "افتح باب الطابعة واسحب الورقة العالقة برفق في اتجاه مسار الورق.",
                    "PAPER_JAM"
                ),
                ErrorCodeEntry(
                    "HP", Regex("""\b(49|79)\.[0-9A-F]{2,6}\b"""),
                    "خطأ داخلي في برنامج الطابعة.",
                    "أطفئ الطابعة، افصل كابل الكهرباء دقيقة، ثم شغّلها من جديد.",
                    null
                )
            )
        )
    }
}

sealed class ErrorScreenOutcome {
    /** No crop was applied. Nothing was read. */
    object NeedsCrop : ErrorScreenOutcome()

    /** The photo is not clear enough to trust. The user is asked for a clearer one; no reading is offered. */
    data class NotClear(val reason: String) : ErrorScreenOutcome()

    /** Nothing matched: show [rawText] only, with no explanation. */
    data class NoMatch(val rawText: String) : ErrorScreenOutcome()

    data class Match(
        val rawText: String,
        val explanationAr: String,
        val nextStepAr: String,
        /** Set only when the app's own diagnostic is currently reporting the same kind of fault. */
        val linkedDiagnostic: String?
    ) : ErrorScreenOutcome()
}

object ErrorScreenReader {
    const val MIN_CONFIDENCE = 0.6f
    private const val MIN_ALNUM = 3

    private val arabicIndic = "٠١٢٣٤٥٦٧٨٩"

    fun normalize(raw: String): String {
        val sb = StringBuilder()
        for (c in raw) {
            val i = arabicIndic.indexOf(c)
            sb.append(if (i >= 0) ('0' + i) else c)
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    fun interpret(
        read: OcrRead,
        vendor: String?,
        table: ErrorCodeTable = ErrorCodeTable.DEFAULT,
        activeDiagnostics: Set<String> = emptySet()
    ): ErrorScreenOutcome {
        if (!read.cropped) return ErrorScreenOutcome.NeedsCrop
        val text = normalize(read.text)
        val confidence = read.meanConfidence
        if (confidence == null) return ErrorScreenOutcome.NotClear("CONFIDENCE_UNKNOWN")
        if (confidence < MIN_CONFIDENCE) return ErrorScreenOutcome.NotClear("LOW_CONFIDENCE")
        if (text.count { it.isLetterOrDigit() } < MIN_ALNUM) return ErrorScreenOutcome.NotClear("TOO_LITTLE_TEXT")
        val entry = table.find(vendor, text.uppercase()) ?: return ErrorScreenOutcome.NoMatch(text)
        val link = entry.diagnosticKind?.takeIf { it in activeDiagnostics }
        return ErrorScreenOutcome.Match(text, entry.explanationAr, entry.nextStepAr, link)
    }
}
