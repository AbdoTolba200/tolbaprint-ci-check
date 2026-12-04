package com.mtolba.printerhubpro.flutter

/**
 * The two numeral styles of spec chapter 12 ("a choice between Arabic and Hindi numerals, with the choice saved").
 * [WESTERN] is 0-9, [ARABIC_INDIC] is the Hindi digits. The two keys are the only values the host stores or returns;
 * the UI maps them to its digit sets. No third value and no default exists here: "never chosen" is null.
 */
object NumeralStyle {
    const val WESTERN = "western"
    const val ARABIC_INDIC = "arabicIndic"
    val ALL: List<String> = listOf(WESTERN, ARABIC_INDIC)

    /** The exact key, or null for anything else (null, blank, wrong case, unknown). */
    fun parse(raw: String?): String? = raw?.takeIf { it in ALL }
}
