package com.mtolba.printerhubpro.brain

import java.util.Locale

/**
 * Finishing the app cannot ask a printer for: stapling, hole punching, binding.
 *
 * The print payload has no field for any of them and no capability source reports a finisher, so a
 * typed request that names one can never be honored. It is found by words here, before any model
 * sees the text, and the whole request is refused with the feature named. Nothing is applied and no
 * part of it is read as a settings change, so the user never gets a quiet drop or a fake success.
 *
 * Words only; the text is never stored or returned, only the closed [Feature] key leaves this object.
 */
object UnsupportedFinishing {
    enum class Feature(val key: String) { STAPLE("staple"), PUNCH("punch"), BIND("bind") }

    /** The first unsupported finishing feature named in [text], or null. */
    fun detect(text: String): Feature? {
        val folded = fold(text)
        if (folded.isEmpty()) return null
        for ((feature, words) in ENGLISH) if (words.any { " $folded ".contains(" $it ") }) return feature
        for ((feature, stems) in ARABIC) if (stems.any { folded.contains(it) }) return feature
        return null
    }

    private val ENGLISH = listOf(
        Feature.STAPLE to listOf("staple", "staples", "stapled", "stapling", "stapler", "finisher"),
        Feature.PUNCH to listOf("punch", "punched", "punching", "hole punch", "holepunch"),
        Feature.BIND to listOf("bind", "binding")
    )

    // Arabic carries prefixes (بالدباسة, والتدبيس), so stems match inside a word.
    private val ARABIC = listOf(
        Feature.STAPLE to listOf("دبس", "دباس", "مدبس", "مدبوس", "دبيس", "دبابيس"),
        Feature.PUNCH to listOf("خرم", "تخريم", "ثقب", "تثقيب"),
        Feature.BIND to listOf("تجليد", "مجلد")
    )

    /** Lowercase, strips Arabic diacritics and tatweel, folds alef, ya and ta-marbuta, other symbols become spaces. */
    private fun fold(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            when {
                ch in '\u064B'..'\u065F' || ch == '\u0670' || ch == '\u0640' -> Unit
                ch == 'أ' || ch == 'إ' || ch == 'آ' || ch == 'ٱ' -> sb.append('ا')
                ch == 'ى' -> sb.append('ي')
                ch == 'ة' -> sb.append('ه')
                ch.isLetterOrDigit() -> sb.append(ch)
                else -> sb.append(' ')
            }
        }
        return sb.toString().trim().replace(Regex(" +"), " ")
    }
}
