package com.mtolba.printerhubpro.brain

import java.util.Locale

/**
 * Reads a failed print job's own words and answers with the fault the user can act on.
 *
 * The engine's failure text is not a fixed vocabulary, so this matches keywords in English and
 * Arabic instead of exact codes. Only the [FaultCode] leaves this object: the job's message is
 * never returned, stored or logged. A message that names nothing recognizable maps to null, and
 * the caller keeps whatever the printer's live state says (or answers nothing at all).
 */
object JobFaultMapper {
    /**
     * The first recognizable fault across [messages], in the order given: the job's own message
     * first, then its diagnostic log. Null when nothing is recognizable.
     */
    fun of(messages: List<String?>): FaultCode? {
        val folded = messages.mapNotNull { it?.let(::fold) }.filter { it.isNotEmpty() }
        for (text in folded) {
            for (rule in RULES) {
                if (rule.matches(text)) return rule.code
            }
        }
        return null
    }

    fun of(message: String?): FaultCode? = of(listOf(message))

    private class Rule(val code: FaultCode, private val words: List<String>) {
        fun matches(text: String): Boolean = words.any { contains(text, it) }
    }

    /**
     * Most specific first. A jam is checked before an empty tray (a jammed sheet is not a missing
     * one), and a named supply before a generic connection line.
     */
    private val RULES = listOf(
        Rule(
            FaultCode.PAPER_JAMMED,
            listOf(
                "jam", "jammed", "paper jam", "media jam", "sheet jam",
                "انحشار", "محشور", "علوق", "ورق عالق", "عالق", "شيت محشور"
            )
        ),
        Rule(
            FaultCode.PAPER_EMPTY,
            listOf(
                "out of paper", "no paper", "paper empty", "paper out", "media empty", "load paper",
                "add paper", "insert paper", "paper tray empty",
                "نفد الورق", "الورق نفد", "مفيش ورق", "لا يوجد ورق", "حط ورق", "ضيف ورق",
                "انتهي الورق", "خلص الورق", "الدرج فاضي"
            )
        ),
        Rule(
            FaultCode.TONER_EMPTY,
            listOf(
                "toner empty", "no toner", "replace toner", "toner out", "toner exhausted",
                "ink empty", "out of ink", "no ink",
                "نفد الحبر", "الحبر نفد", "الحبر خلص", "غير الحبر", "استبدل الحبر",
                "نفد التونر", "التونر نفد", "غير التونر"
            )
        ),
        Rule(
            FaultCode.TONER_LOW,
            listOf(
                "toner low", "low toner", "ink low", "low ink", "toner almost empty",
                "الحبر منخفض", "الحبر قليل", "حبر قليل", "التونر منخفض"
            )
        ),
        Rule(
            FaultCode.TRAY_MISMATCH,
            listOf(
                "tray", "paper size mismatch", "media size", "wrong paper size", "size mismatch",
                "الدرج", "حجم الورق", "مقاس الورق"
            )
        ),
        Rule(
            FaultCode.PRINTER_OFFLINE,
            listOf(
                "offline", "unreachable", "not reachable", "cannot connect", "can not connect",
                "connect failed", "connection", "timed out", "timeout", "not responding",
                "no response", "refused", "host down", "network error",
                "غير متصل", "تعذر الاتصال", "فشل الاتصال", "انتهت المهله", "لا يستجيب", "لا يرد"
            )
        ),
        Rule(
            FaultCode.SLOW_RESPONSE,
            listOf(
                "slow", "busy", "queue full", "spool", "still processing",
                "بطيء", "مشغول", "الطابور ممتلئ"
            )
        )
    )

    /**
     * Lowercase, strips Arabic diacritics and tatweel, folds alef/ya/ta-marbuta, maps Arabic-Indic
     * digits, and turns every other non-letter into a space so "media-jam" reads as "media jam".
     */
    private fun fold(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            when {
                ch in '\u064B'..'\u065F' || ch == '\u0670' || ch == '\u0640' -> Unit
                ch == 'أ' || ch == 'إ' || ch == 'آ' || ch == 'ٱ' -> sb.append('ا')
                ch == 'ى' -> sb.append('ي')
                ch == 'ة' -> sb.append('ه')
                ch in '\u0660'..'\u0669' -> sb.append('0' + (ch - '\u0660'))
                ch == '\'' -> Unit
                ch.isLetterOrDigit() -> sb.append(ch)
                else -> sb.append(' ')
            }
        }
        return sb.toString().trim().replace(SPACES, " ")
    }

    private fun contains(text: String, word: String): Boolean {
        val key = fold(word)
        if (key.isEmpty()) return false
        return if (isAscii(key)) " $text ".contains(" $key ") else text.contains(key)
    }

    private fun isAscii(s: String) = s.all { it.code < 128 }

    private val SPACES = Regex(" +")
}
