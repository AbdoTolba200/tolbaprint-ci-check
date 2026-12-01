package com.mtolba.printerhubpro.flutter

import java.util.Locale

/** Pure helpers for list-only supplies (drum, fuser, waste bottle, ...). No Android types. */
object SupplyNames {
    private val CARTRIDGE_WORDS = Regex("(^|_)(toner|ink|cartridge|ribbon|tank)(_|$)")
    private val NON_CARTRIDGE_WORDS = Regex("(^|_)(waste|drum|fuser|transfer|belt|maintenance|kit|collector|imaging|reservoir)(_|$)")

    /** Same normalisation the telemetry map keys use: lowercase, runs of non [a-z0-9] become "_". */
    fun key(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_')

    fun tokens(vararg raw: String): List<String> = raw.map { key(it) }.filter { it.isNotBlank() }

    /**
     * Toner / ink cartridges are already listed through the colour channels, so a plain cartridge
     * name is skipped to avoid duplicates. Waste containers, drums, fuser units and the like are
     * kept even when the name contains "toner" (for example "waste toner").
     */
    fun isListOnlySupply(key: String): Boolean {
        if (key.isBlank()) return false
        return !CARTRIDGE_WORDS.containsMatchIn(key) || NON_CARTRIDGE_WORDS.containsMatchIn(key)
    }

    fun displayName(key: String): String =
        key.split('_').filter { it.isNotBlank() }
            .joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.US) } }
            .ifBlank { key }
}
