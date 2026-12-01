package com.mtolba.printerhubpro.brain.memory

import java.util.Locale

/**
 * Text normalisation shared by the PII cleaner, the glossary and the embedder.
 * Pure Kotlin (no Android imports) so it runs in plain JVM unit tests.
 */
object TextNorm {

    /** Arabic-Indic (U+0660..0669) and Persian (U+06F0..06F9) digits to ASCII; other chars untouched. */
    fun asciiDigits(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            sb.append(
                when (c) {
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    '\u066B' -> '.'   // Arabic decimal separator
                    '\u066C' -> ','   // Arabic thousands separator
                    else -> c
                }
            )
        }
        return sb.toString()
    }

    /**
     * Folding for MATCHING only (glossary lookup, embedding, dedupe). Never shown to the user.
     * Removes tashkeel and tatweel, folds alef variants, alef maqsura and ta marbuta,
     * lower-cases, turns placeholders like <NAME> into the token ph_name, and replaces
     * every other non letter/digit char with a space.
     */
    fun fold(text: String): String {
        val src = asciiDigits(text).replace(PLACEHOLDER) { "ph_" + it.groupValues[1].lowercase(Locale.ROOT) + " " }
        val sb = StringBuilder(src.length)
        var lastSpace = true
        for (raw in src) {
            val c = when (raw) {
                '\u0623', '\u0625', '\u0622', '\u0671' -> '\u0627'
                '\u0649' -> '\u064A'
                '\u0629' -> '\u0647'
                else -> raw
            }
            val skip = c == '\u0640' || c in '\u064B'..'\u065F' || c == '\u0670'
            if (skip) continue
            if (c.isLetterOrDigit() || c == '_') {
                sb.append(c.lowercaseChar())
                lastSpace = false
            } else if (!lastSpace) {
                sb.append(' ')
                lastSpace = true
            }
        }
        return sb.toString().trim().lowercase(Locale.ROOT)
    }

    fun tokens(text: String): List<String> {
        val f = fold(text)
        return if (f.isEmpty()) emptyList() else f.split(' ')
    }

    /** "ar" if the text has more Arabic letters than Latin letters, "en" if the reverse, else "und". */
    fun language(text: String): String {
        var ar = 0
        var la = 0
        for (c in text) {
            if (c in '\u0600'..'\u06FF') ar++ else if (c in 'a'..'z' || c in 'A'..'Z') la++
        }
        return when {
            ar == 0 && la == 0 -> "und"
            ar >= la -> "ar"
            else -> "en"
        }
    }

    private val PLACEHOLDER = Regex("<([A-Z]+)>")
}
