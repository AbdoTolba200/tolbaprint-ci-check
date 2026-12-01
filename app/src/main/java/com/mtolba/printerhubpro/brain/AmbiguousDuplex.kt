package com.mtolba.printerhubpro.brain

import java.util.Locale

/**
 * A typed request that asks for duplex without saying which edge.
 *
 * Neither reader may guess the edge: the rules never infer it (starter rule) and the model's answer
 * schema has no "unspecified", so it would pick DUPLEX_LONG or DUPLEX_SHORT on its own and nothing
 * downstream could tell the guess from the user's words. The mention is found by words here, before
 * any reader or model sees the text, and the bridge answers with a clarification state that names
 * the missing edge. Nothing is applied.
 *
 * An edge word anywhere in the text (long, short, both sides, one side, الوشين, وجه واحد, ضهر and
 * the like) lets the request through: the rules reader already maps those. A negated mention
 * ("بدون دوبلكس") also passes: the reader turns it into SIMPLEX.
 *
 * Words only; the text is never stored or returned.
 */
object AmbiguousDuplex {
    /** True when [text] names duplex or double-sided but no edge word. */
    fun detect(text: String): Boolean {
        val folded = fold(text)
        if (folded.isEmpty()) return false
        val padded = " $folded "
        val at = firstIndex(padded, folded) ?: return false
        if (isNegated(folded, at)) return false
        if (ENGLISH_EDGE.any { padded.contains(" $it ") }) return false
        if (ARABIC_EDGE.any { folded.contains(it) }) return false
        return true
    }

    private fun firstIndex(padded: String, folded: String): Int? {
        var best: Int? = null
        for (w in ENGLISH_DUPLEX) {
            val at = padded.indexOf(" $w ")
            if (at >= 0 && (best == null || at < best)) best = at
        }
        for (w in ARABIC_DUPLEX) {
            val at = folded.indexOf(w)
            if (at >= 0 && (best == null || at < best)) best = at
        }
        return best
    }

    /** A negator in the two tokens before the mention ("بدون دوبلكس", "no duplex") means SIMPLEX. */
    private fun isNegated(folded: String, at: Int): Boolean {
        val before = folded.substring(0, at.coerceIn(0, folded.length)).trim()
        if (before.isEmpty()) return false
        return before.split(" ").filter { it.isNotEmpty() }.takeLast(2).any { it in NEGATORS }
    }

    private val NEGATORS = setOf("مش", "بدون", "دون", "بلا", "غير", "ليس", "لا", "no", "without", "not", "dont", "don")

    private val ENGLISH_DUPLEX = listOf("duplex", "double sided", "two sided", "2 sided")
    private val ARABIC_DUPLEX = listOf("دوبلكس", "دبلكس", "دوبليكس")

    private val ENGLISH_EDGE = listOf(
        "long", "short", "long edge", "short edge", "both sides", "one side", "one sided", "single sided", "simplex"
    )

    // Arabic carries prefixes (على الوشين, بالحافة), so stems match inside a word. وجه and وش cover
    // وجهين / الوشين / وجه واحد / وش واحد / وش وضهر; ناحيه covers ناحيتين and ناحيه واحده.
    private val ARABIC_EDGE = listOf("طويل", "قصير", "حافه", "وجه", "وش", "ناحيه", "ضهر")

    /** Lowercase, strips Arabic diacritics and tatweel, folds alef, ya and ta-marbuta, other symbols become spaces. */
    private fun fold(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            when {
                ch in 'ً'..'ٟ' || ch == 'ٰ' || ch == 'ـ' -> Unit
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
