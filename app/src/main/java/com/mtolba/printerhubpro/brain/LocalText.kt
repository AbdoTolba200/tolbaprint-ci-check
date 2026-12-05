package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import java.util.Locale

/**
 * Free text that never leaves the device.
 *
 * Deliberately NOT part of [BrainRequest]: BrainRequest is what a cloud serializer can see, and
 * every type in it is enums, numbers and ids. A [LocalTextRequest] is a different type, so no
 * cloud provider, field mapper or router cloud path can accept it. It is not a data class, its
 * toString never prints the text, and equality is by identity, so it cannot end up in a log line,
 * a map key or an audit record by accident. Nothing in this package stores it.
 */
class LocalText(text: String, maxChars: Int) {
    private val value: String = text.trim().take(maxChars)

    val isBlank: Boolean get() = value.isEmpty()

    /** The only way to read the text. Call it only inside on-device processing. */
    fun read(): String = value

    override fun toString(): String = "LocalText(redacted)"
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)

    companion object {
        const val MAX_REQUEST_CHARS = 280
        const val MAX_OCR_CHARS = 600
        fun request(text: String) = LocalText(text, MAX_REQUEST_CHARS)
        fun ocr(text: String) = LocalText(text, MAX_OCR_CHARS)
    }
}

/**
 * The user's short print request (Arabic, Egyptian or English) and optionally an OCR snippet of
 * the document, plus the structured facts the gate needs. On-device only. The answer is still
 * [BrainResult.Settings] and still passes the same gate as every other suggestion.
 */
class LocalTextRequest(
    val printer: PrinterFacts,
    val doc: DocFacts,
    val current: SettingsChoice,
    val text: LocalText,
    val ocrSnippet: LocalText? = null
) {
    /** The text-free request the gate validates against. It carries no free text. */
    fun structuredRequest(): BrainRequest.SuggestSettings =
        BrainRequest.SuggestSettings(printer, doc, emptyList(), current)

    override fun toString(): String = "LocalTextRequest(redacted)"
}

/** An on-device model that reads [LocalTextRequest]. Must never use the network. Null = abstain. */
interface LocalTextProvider {
    suspend fun interpret(request: LocalTextRequest): BrainResult.Settings?

    /**
     * Like [interpret], but may answer with [BrainResult.Ask] (a question about a setting the user already
     * chose). The default never asks, so a provider that predates ask behaves exactly as before. An Ask must
     * never be applied as a change.
     */
    suspend fun interpretOrAsk(request: LocalTextRequest): BrainResult? = interpret(request)
}

/**
 * Rules-only reading of a print request. Works with no model. Understands Arabic (diacritics,
 * alef/ya/ta-marbuta variants and Arabic-Indic digits are normalized), Egyptian phrasing such as
 * "وش وضهر" and "من غير ألوان", and English. Changes only the fields the user named; the OCR
 * snippet is ignored here (only a model reads it).
 */
object RulesTextInterpreter {
    private val NEGATORS = setOf("مش", "بدون", "دون", "بلا", "غير", "ليس", "لا", "no", "without", "not", "dont", "don't")

    private val COLOR = listOf("الوان", "ملون", "color", "colour", "colored")
    private val MONO = listOf("ابيض واسود", "ابيض والاسود", "ابيض و اسود", "اسود وابيض", "اسود والابيض", "اسود و ابيض", "black and white", "black white", "bw", "mono", "grayscale", "رمادي")
    private val DUPLEX_LONG = listOf("وجهين", "وش وضهر", "وش و ضهر", "ناحيتين", "duplex", "both sides", "two sided", "double sided", "2 sided")
    private val DUPLEX_SHORT = listOf("الحافه القصيره", "short edge")
    private val SIMPLEX = listOf("وجه واحد", "ناحيه واحده", "single sided", "one sided", "one side", "simplex")
    private val HIGH = listOf("جوده عاليه", "جوده عالي", "احسن جوده", "high quality", "best quality")
    private val DRAFT = listOf(
        "مسوده", "توفير", "وفر الحبر", "وفر حبر", "وفر في الحبر", "وفر التونر", "draft", "economy",
        "save ink", "ink saver", "save toner", "toner saver"
    )
    private val PHOTO = listOf("صوره", "صور", "فوتو", "photo")

    fun interpret(request: LocalTextRequest): BrainResult.Settings {
        val text = normalize(request.text.read())
        var c = request.current
        var hits = 0

        val monoAt = firstIndex(text, MONO)
        val colorAt = firstIndex(text, COLOR)
        if (monoAt >= 0 && colorAt >= 0 && !isNegated(text, colorAt)) {
            // Both asked for: ambiguous, leave color as it is.
        } else if (monoAt >= 0 && !isNegated(text, monoAt)) {
            c = c.copy(colorMode = ColorMode.MONO); hits++
        } else if (monoAt >= 0) {
            c = c.copy(colorMode = ColorMode.COLOR); hits++
        } else if (colorAt >= 0) {
            c = c.copy(colorMode = if (isNegated(text, colorAt)) ColorMode.MONO else ColorMode.COLOR); hits++
        }

        val simplexAt = firstIndex(text, SIMPLEX)
        val shortAt = firstIndex(text, DUPLEX_SHORT)
        val longAt = firstIndex(text, DUPLEX_LONG)
        if (simplexAt >= 0 && !isNegated(text, simplexAt)) {
            c = c.copy(duplexMode = DuplexMode.SIMPLEX); hits++
        } else if (longAt >= 0 || shortAt >= 0) {
            val at = if (longAt >= 0) longAt else shortAt
            val duplexMode = when {
                isNegated(text, at) -> DuplexMode.SIMPLEX
                shortAt >= 0 -> DuplexMode.DUPLEX_SHORT
                else -> DuplexMode.DUPLEX_LONG
            }
            c = c.copy(duplexMode = duplexMode); hits++
        }

        val highAt = firstIndex(text, HIGH)
        val draftAt = firstIndex(text, DRAFT)
        if (highAt >= 0 && draftAt < 0 && !isNegated(text, highAt)) {
            c = c.copy(quality = PrintQuality.HIGH); hits++
        } else if (draftAt >= 0 && highAt < 0 && !isNegated(text, draftAt)) {
            c = c.copy(quality = PrintQuality.DRAFT); hits++
        }

        if (firstIndex(text, PHOTO) >= 0) {
            if (colorAt < 0 && monoAt < 0) { c = c.copy(colorMode = ColorMode.COLOR); hits++ }
            if (highAt < 0 && draftAt < 0) { c = c.copy(quality = PrintQuality.HIGH); hits++ }
        }

        val size = when {
            hasToken(text, "a4") -> PaperSize.A4
            hasToken(text, "a5") -> PaperSize.A5
            hasToken(text, "letter") || text.contains("ليتر") -> PaperSize.LETTER
            hasToken(text, "legal") || text.contains("ليجال") -> PaperSize.LEGAL
            else -> null
        }
        if (size != null) { c = c.copy(paperSize = size); hits++ }

        val tray = when {
            text.contains("درج 1") || text.contains("tray 1") || hasToken(text, "tray1") -> PaperSource.TRAY1
            text.contains("درج 2") || text.contains("tray 2") || hasToken(text, "tray2") -> PaperSource.TRAY2
            else -> null
        }
        if (tray != null) { c = c.copy(paperSource = tray); hits++ }

        parseCopies(text)?.let { c = c.copy(copies = it); hits++ }

        return if (hits == 0) {
            BrainResult.Settings(request.current, BrainMeta(0f, BrainSource.RULES, ReasonKey.NO_CHANGE))
        } else {
            BrainResult.Settings(c, BrainMeta(EXPLICIT_REQUEST_CONFIDENCE, BrainSource.RULES, ReasonKey.FROM_REQUEST))
        }
    }

    const val EXPLICIT_REQUEST_CONFIDENCE = 0.9f
    private val COPIES_NUMBER = Regex("""(?<![\p{L}\p{N}])(\d{1,3}) ?(نسخ|نسخه|نسخة|copies|copy)""")
    private val COPIES_NUMBER_AFTER = Regex("""(نسخ|نسخه|copies) ?(\d{1,3})(?![\p{L}\p{N}])""")

    /** "3 نسخ", "نسختين", "3 copies", "two copies". 1 to 99, else null. */
    private fun parseCopies(text: String): Int? {
        val n = COPIES_NUMBER.find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: COPIES_NUMBER_AFTER.find(text)?.groupValues?.get(2)?.toIntOrNull()
            ?: when {
                text.contains("نسختين") || hasToken(text, "two copies") -> 2
                text.contains("نسخه واحده") || hasToken(text, "one copy") || hasToken(text, "single copy") -> 1
                else -> null
            }
        return n?.takeIf { it in 1..99 }
    }

    /** Lowercase, strips diacritics and tatweel, folds alef/ya/ta-marbuta, maps Arabic-Indic digits, turns punctuation into spaces. */
    fun normalize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            when {
                ch in '\u064B'..'\u065F' || ch == '\u0670' || ch == '\u0640' -> Unit
                ch == 'أ' || ch == 'إ' || ch == 'آ' || ch == 'ٱ' -> sb.append('ا')
                ch == 'ى' -> sb.append('ي')
                ch == 'ة' -> sb.append('ه')
                ch in '\u0660'..'\u0669' -> sb.append('0' + (ch - '\u0660'))
                ch == '\'' || ch.isLetterOrDigit() -> sb.append(ch)
                else -> sb.append(' ')
            }
        }
        return sb.toString().trim().replace(Regex(" +"), " ")
    }

    private fun isAscii(s: String) = s.all { it.code < 128 }

    private fun firstIndex(text: String, keywords: List<String>): Int {
        var best = -1
        for (k in keywords) {
            val key = normalize(k)
            val at = if (isAscii(key)) tokenIndex(text, key) else text.indexOf(key)
            if (at >= 0 && (best < 0 || at < best)) best = at
        }
        return best
    }

    private fun tokenIndex(text: String, key: String): Int {
        val padded = " $text "
        val at = padded.indexOf(" $key ")
        return if (at < 0) -1 else at
    }

    private fun hasToken(text: String, key: String) = tokenIndex(text, key) >= 0

    /**
     * Words that name a setting. A negator never reaches across one of these: in "no color, two sided"
     * the "no" belongs to color only, so duplex is not negated.
     */
    private val SETTING_WORDS = setOf(
        "الوان", "ملون", "color", "colour", "colored", "ابيض", "اسود", "الابيض", "الاسود", "white", "black",
        "mono", "bw", "grayscale", "رمادي", "وجهين", "الوجهين", "وش", "وضهر", "ناحيتين", "duplex", "sided", "side",
        "simplex", "جوده", "مسوده", "توفير", "draft", "economy", "quality", "صوره", "صور", "فوتو", "photo",
        "نسخ", "نسخه", "copies", "copy"
    )

    private fun isNegated(text: String, at: Int): Boolean {
        // Start from the beginning of the token that holds the match ("الوجهين" matched at "وجهين").
        val tokenStart = text.lastIndexOf(' ', at.coerceIn(0, text.length)) + 1
        val before = text.substring(0, tokenStart).trim().split(" ").filter { it.isNotEmpty() }
        // Look at the two nearest tokens, nearest first. Stop at the first other setting word.
        for (t in before.takeLast(2).asReversed()) {
            if (t in NEGATORS) return true
            if (t in SETTING_WORDS) return false
        }
        return false
    }
}
