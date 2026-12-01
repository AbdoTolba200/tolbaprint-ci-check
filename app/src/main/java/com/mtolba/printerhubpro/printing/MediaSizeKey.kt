package com.mtolba.printerhubpro.printing

/**
 * 7a P1: one canonical key for a paper size, used on both sides of every comparison.
 *
 * The bug this fixes: the engine compared "A4" against an IPP keyword like iso_a4_210x297mm or a
 * free-text tray label from SNMP with equals(ignoreCase). Neither matches, so a printer that does have
 * A4 was rejected with SIZE_UNSUPPORTED. Comparing dimensions is the only thing that survives all
 * three spellings (keyword, human name, millimetres).
 *
 * Unparseable input returns null, and null means "cannot compare", never "does not match": an unknown
 * size must not reject a printer, or the same class of bug comes back in the other direction.
 */
object MediaSizeKey {

    private data class Dim(val short: Int, val long: Int)

    /** Canonical names, in millimetres, short edge first. */
    private val KNOWN = linkedMapOf(
        "a3" to Dim(297, 420),
        "a4" to Dim(210, 297),
        "a5" to Dim(148, 210),
        "a6" to Dim(105, 148),
        "b5" to Dim(176, 250),
        "letter" to Dim(216, 279),
        "legal" to Dim(216, 356),
        "executive" to Dim(184, 267),
        "tabloid" to Dim(279, 432),
        "statement" to Dim(140, 216),
        "folio" to Dim(210, 330),
        "photo_10x15" to Dim(102, 152)
    )

    /** Alternative spellings that are not a plain name match. */
    private val ALIASES = mapOf(
        "us letter" to "letter", "8.5x11" to "letter", "8.5x11in" to "letter", "na_letter" to "letter",
        "us legal" to "legal", "8.5x14" to "legal", "na_legal" to "legal",
        "11x17" to "tabloid", "ledger" to "tabloid", "iso_a4" to "a4", "iso_a3" to "a3",
        "iso_a5" to "a5", "iso_b5" to "b5", "jis_b5" to "b5", "4x6" to "photo_10x15"
    )

    private val DIMS = Regex("(\\d+(?:[.,]\\d+)?)\\s*(?:x|\\*|×|by)\\s*(\\d+(?:[.,]\\d+)?)")

    /** Canonical size name, or null when the string cannot be understood. */
    fun canonical(raw: String?): String? {
        val text = raw?.trim()?.lowercase()?.replace('_', ' ')?.replace('-', ' ') ?: return null
        if (text.isEmpty()) return null

        ALIASES[text]?.let { return it }
        // Exact name match, allowing trailing qualifiers such as "a4 210x297mm".
        val words = text.split(' ', '(', ')', ',', '/').filter { it.isNotBlank() }
        words.firstOrNull { it in KNOWN }?.let { return it }
        words.firstOrNull { it in ALIASES }?.let { return ALIASES[it] }

        val m = DIMS.find(text) ?: return null
        val inches = text.contains("in") || text.contains("\"")
        var a = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        var b = m.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
        if (inches || (a < 30.0 && b < 30.0)) {
            a *= 25.4
            b *= 25.4
        }
        val short = minOf(a, b).toInt()
        val long = maxOf(a, b).toInt()
        return KNOWN.entries.firstOrNull { (_, d) ->
            kotlin.math.abs(d.short - short) <= 4 && kotlin.math.abs(d.long - long) <= 4
        }?.key
    }

    /**
     * True when the two strings name the same size. When either side cannot be understood, this falls
     * back to a loose text comparison and never claims a mismatch it cannot prove.
     */
    /**
     * Tri-state comparison for the two printer-level checks: true = same paper, false = provably
     * different, null = cannot tell. A caller that reads null as a mismatch rejects a printer over a
     * label it could not parse, which is how an Arabic tray name became NO_TRAY_WITH_SIZE.
     */
    fun compatible(need: String?, reported: String?): Boolean? {
        if (need == null || reported == null) return null
        val a = canonical(need)
        val b = canonical(reported)
        if (a == null || b == null) {
            return if (reported.trim().equals(need.trim(), ignoreCase = true)) true else null
        }
        return a == b
    }

    fun sameSize(one: String?, other: String?): Boolean {
        if (one == null || other == null) return false
        val a = canonical(one)
        val b = canonical(other)
        if (a != null && b != null) return a == b
        return other.trim().equals(one.trim(), ignoreCase = true) ||
            other.trim().lowercase().contains(one.trim().lowercase())
    }
}
