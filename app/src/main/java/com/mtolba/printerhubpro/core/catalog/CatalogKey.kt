package com.mtolba.printerhubpro.core.catalog

import java.util.Locale

/**
 * Normalisation for the OpenPrinting model catalog. It mirrors build_catalog.py in the catalog repo: lower case,
 * the words "series" and "printer" dropped, a leading make removed from the model, everything but a-z and 0-9
 * removed, a few vendor aliases folded. A match is always an EXACT equality of two such keys. There is no prefix,
 * contains or similarity matching anywhere in this package.
 */
internal object CatalogKey {
    private val MAKE_ALIASES = mapOf(
        "hewlett-packard" to "hp", "hewlett packard" to "hp", "lexmark international" to "lexmark",
        "seiko epson" to "epson", "kyocera mita" to "kyocera", "kyocera-mita" to "kyocera",
        "oki data" to "oki", "okidata" to "oki", "fujixerox" to "fuji xerox"
    )
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val NOISE_WORDS = Regex("\\b(series|printer)\\b")

    fun alnum(s: String): String = s.lowercase(Locale.ROOT).replace(NON_ALNUM, "")

    fun make(raw: String): String {
        val m = raw.trim().lowercase(Locale.ROOT)
        return alnum(MAKE_ALIASES[m] ?: m)
    }

    /** The make spellings the aliases fold into [canonicalMake], used to find a make written as a prefix. */
    fun makeSpellings(canonicalMake: String): List<String> {
        val canon = canonicalMake.trim().lowercase(Locale.ROOT)
        val aliases = MAKE_ALIASES.filterValues { it == canon }.keys
        return (listOf(canon) + aliases).distinct()
    }

    fun model(rawModel: String, rawMake: String): String {
        var m = rawModel.trim().lowercase(Locale.ROOT).replace(NOISE_WORDS, "").trim()
        val mk = rawMake.trim().lowercase(Locale.ROOT)
        if (mk.isNotEmpty()) {
            // A printer may report MFG "Hewlett-Packard" and a model that starts with "HP": strip any spelling of the make.
            val spellings = (listOf(mk) + makeSpellings(MAKE_ALIASES[mk] ?: mk)).distinct()
            for (sp in spellings) {
                val stripped = m.replace(Regex("^" + Regex.escape(sp) + "\\s+"), "")
                if (stripped != m) { m = stripped; break }
            }
        }
        return alnum(m)
    }

    fun key(rawMake: String, rawModel: String): String = make(rawMake) + "|" + model(rawModel, rawMake)

    fun slug(s: String): String = s.lowercase(Locale.ROOT).replace(NON_ALNUM, "-").trim('-')

    /** DNS-SD "product" is written "(Model)"; strip one pair of brackets. */
    fun unbracket(s: String): String = s.trim().removePrefix("(").removeSuffix(")").trim()
}
