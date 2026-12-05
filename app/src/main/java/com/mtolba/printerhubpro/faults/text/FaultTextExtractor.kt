package com.mtolba.printerhubpro.faults.text

/**
 * Reads the fault text the user or the device gives (the line on the printer's display, or the text
 * read off its error screen) and resolves it to the one record in the vendor error-code database that
 * it names.
 *
 * This is the piece that turns fault text into a database record. It does not read the database file
 * and it does not decide what to show: the caller maps database records into [FaultKeyRecord] and
 * keeps the record it gets back by index. It needs no model, no network and no Android type.
 *
 * What it will not do, on purpose:
 *
 * - **No nearest match.** Every alternative of a key has to appear in the text as whole words or as a
 *   whole code. "Toner Missing" is not "No Toner", and "13.02" is not "13.02.yz". No match returns
 *   null, which the caller shows as the raw text with no fix.
 * - **No cross-family match.** A key only counts for the family passed in. A Canon code never
 *   resolves against an HP printer.
 * - **No light-pattern match.** A light pattern is a thing you look at, not text; those records are
 *   skipped rather than guessed at from words.
 * - **No invented wildcards.** The only wildcards honoured are the ones the vendor's own key uses:
 *   a standalone `XX` or `##` token, and a trailing `.yz` / `.xy` component, each meaning two
 *   characters the vendor varies.
 */
object FaultTextExtractor {

    /** Two characters the vendor varies. */
    private const val WILDCARD = "[#0-9A-Z]{2}"

    private const val LEFT_EDGE = "(?<![0-9A-Z])"
    private const val RIGHT_EDGE = "(?![0-9A-Z])"
    private const val META = "\\^$.|?*+()[]{}"

    private val SPACES = Regex("\\s+")
    private val ALTERNATIVE_SPLIT = Regex("\\s*/\\s*")
    private val TOKEN_SPLIT = Regex("[^0-9A-Z]+")
    private val TRAILING_WILDCARD = Regex("^(.*)\\.(##|XX|yz|xy)$", RegexOption.IGNORE_CASE)
    private val CODE_SHAPE = Regex("^[#A-Z0-9.\\-]+$")

    /**
     * The form fault text is compared in: upper case, one space between words, and the characters
     * an OCR pass or a copy/paste commonly swaps for ASCII.
     */
    fun normalize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch == '\u00A0' || ch == '\u2007' || ch == '\u202F' -> sb.append(' ')
                ch == '\u2010' || ch == '\u2011' || ch == '\u2012' ||
                    ch == '\u2013' || ch == '\u2014' || ch == '\u2212' -> sb.append('-')
                ch == '\u2018' || ch == '\u2019' -> sb.append('\'')
                ch == '\u201C' || ch == '\u201D' -> sb.append('"')
                ch.code == 0x200B || ch.code == 0x200C || ch.code == 0x200D || ch.code == 0xFEFF -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString().uppercase().replace(SPACES, " ").trim()
    }

    /**
     * The record this fault text names in [family], or null when it names none.
     *
     * [records] is the whole database in any order; only records whose family matches are considered.
     * A key with more words beats a key with fewer, so "No Paper T1" is not answered with "No Paper".
     */
    fun extract(family: String?, rawText: String, records: List<FaultKeyRecord>): FaultTextMatch? {
        val wanted = family?.trim().orEmpty()
        if (wanted.isEmpty()) return null
        val text = normalize(rawText)
        if (text.isEmpty()) return null

        var best: FaultTextMatch? = null
        var bestWords = -1
        var bestSpan = -1

        for (record in records) {
            if (!record.family.trim().equals(wanted, ignoreCase = true)) continue
            if (record.kind == FaultKeyKind.LIGHT_PATTERN) continue
            for (alternative in alternatives(record.value)) {
                val body = patternBody(alternative) ?: continue
                val found = Regex(LEFT_EDGE + body + RIGHT_EDGE).find(text) ?: continue
                val words = alternative.uppercase().split(TOKEN_SPLIT).count { it.isNotEmpty() }
                val span = found.value.length
                if (words > bestWords || (words == bestWords && span > bestSpan)) {
                    bestWords = words
                    bestSpan = span
                    best = FaultTextMatch(
                        recordIndex = record.recordIndex,
                        family = record.family,
                        recordKind = record.kind,
                        recordKey = record.value,
                        alternative = alternative,
                        matchedText = found.value,
                        basis = if (CODE_SHAPE.matches(alternative.uppercase()) && alternative.any { it.isDigit() })
                            FaultTextBasis.ERROR_CODE else FaultTextBasis.DISPLAY_MESSAGE,
                    )
                }
            }
        }
        return best
    }

    /** One database key can name several keys of the same record, written " / " apart. */
    private fun alternatives(value: String): List<String> =
        value.split(ALTERNATIVE_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }

    private fun patternBody(alternative: String): String? {
        val words = alternative.uppercase().split(SPACES).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val sb = StringBuilder()
        for ((index, word) in words.withIndex()) {
            if (index > 0) {
                sb.append(if (word.first().isLetterOrDigit()) "\\s+" else "\\s*")
            }
            sb.append(wordPattern(word))
        }
        return sb.toString()
    }

    private fun wordPattern(word: String): String {
        if (word == "XX" || word == "##") return WILDCARD
        val trailing = TRAILING_WILDCARD.find(word)
        if (trailing != null) {
            return escape(trailing.groupValues[1]) + "\\." + WILDCARD
        }
        val sb = StringBuilder()
        for (ch in word) {
            if (ch == '-') sb.append("[\\s\\-]?") else sb.append(escapeChar(ch))
        }
        return sb.toString()
    }

    private fun escape(literal: String): String =
        literal.map { escapeChar(it) }.joinToString("")

    private fun escapeChar(ch: Char): String = if (META.indexOf(ch) >= 0) "\\" + ch else ch.toString()
}
