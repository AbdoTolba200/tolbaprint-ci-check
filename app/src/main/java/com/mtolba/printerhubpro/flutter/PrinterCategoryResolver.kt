package com.mtolba.printerhubpro.flutter

import java.util.Locale

/**
 * Which family of printer a troubleshooting guide is written for.
 *
 * This is routing for guide text, not a claim about hardware. [GENERIC] is always a correct
 * answer, so every printer has a guide even when nothing identifies it. The keys are stable and
 * lowercase because the Flutter side builds guide ids from them.
 */
enum class PrinterCategory(val key: String) {
    INKJET("inkjet"),
    LASER("laser"),
    THERMAL("thermal"),
    LABEL("label"),
    GENERIC("generic");

    companion object {
        /** Unknown or empty keys read as [GENERIC]; a guide id is never left without a category. */
        fun fromKey(key: String): PrinterCategory {
            val wanted = key.trim().lowercase(Locale.US)
            return values().firstOrNull { it.key == wanted } ?: GENERIC
        }
    }
}

/**
 * Reads the printer hints the engine already stores and answers with the closest guide family.
 *
 * Evidence order, strongest first: the matched profile's image hint, the profile key, the
 * discovery device kind, then the identity strings (catalog name, model and brand hints, the
 * printer's own names, the web title). Nothing here reads live state and nothing here decides
 * what the printer is called; a device that matches nothing is [PrinterCategory.GENERIC] rather
 * than a guess.
 *
 * The inputs are plain strings so this can be tested without Android, and so the caller passes
 * exactly the fields it wants considered.
 */
object PrinterCategoryResolver {

    fun of(
        profileKey: String = "",
        imageHint: String = "",
        vendorProfile: String = "",
        deviceKind: String = "",
        identity: String = ""
    ): PrinterCategory {
        val hint = imageHint.trim().lowercase(Locale.US)
        val profile = profileKey.trim().lowercase(Locale.US)
        val kind = deviceKind.trim().lowercase(Locale.US)
        val words = normalized(listOf(identity, vendorProfile, deviceKind).joinToString(" "))

        if (hint in LABEL_HINTS || profile.startsWithAny(LABEL_PROFILES) || kind == KIND_LABEL_OR_THERMAL) {
            return PrinterCategory.LABEL
        }
        if (words.hasAny(LABEL_WORDS)) return PrinterCategory.LABEL
        if (words.hasAny(THERMAL_WORDS)) return PrinterCategory.THERMAL
        if (hint in LASER_HINTS || profile.startsWithAny(LASER_PROFILES) || words.hasAny(LASER_WORDS)) {
            return PrinterCategory.LASER
        }
        if (hint in INKJET_HINTS || profile.startsWithAny(INKJET_PROFILES) || words.hasAny(INKJET_WORDS)) {
            return PrinterCategory.INKJET
        }
        return PrinterCategory.GENERIC
    }

    // The profile keys the engine writes are "<key>_<confidence>", so prefixes, not equality.
    private val LABEL_PROFILES = listOf("label_printer")
    private val LASER_PROFILES = listOf(
        "xerox_workcentre", "ricoh_mp", "kyocera_ecosys", "lexmark_ms_cx",
        "samsung_legacy", "canon_enterprise"
    )
    private val INKJET_PROFILES = listOf("epson_ink", "canon_photo")

    private val LABEL_HINTS = setOf("label-thermal")
    private val LASER_HINTS = setOf("laser-office", "mfp-enterprise")
    private val INKJET_HINTS = setOf("inktank", "photo-pixma")

    private const val KIND_LABEL_OR_THERMAL = "labelorthermal"

    private val LABEL_WORDS = listOf("label", "labels", "zebra", "zpl", "barcode")
    private val THERMAL_WORDS = listOf("thermal", "receipt", "pos", "roll")
    private val LASER_WORDS = listOf(
        "laser", "laserjet", "imagerunner", "workcentre", "workcenter", "ecosys", "phaser", "colour laser"
    )
    private val INKJET_WORDS = listOf(
        "inkjet", "inktank", "ecotank", "pixma", "officejet", "deskjet", "workforce", "maxify", "bubblejet"
    )

    /**
     * Lowercase, every run of non-ASCII-alphanumerics becomes one space, padded with single
     * spaces on both ends so a word match cannot land inside a longer token ("Zebralaser").
     * Arabic identity text is separators here: categories come from Latin model names only.
     */
    private fun normalized(raw: String): String {
        val sb = StringBuilder(raw.length + 2)
        sb.append(' ')
        var pendingSpace = false
        for (ch in raw.lowercase(Locale.US)) {
            if (ch in 'a'..'z' || ch in '0'..'9') {
                if (pendingSpace && sb.length > 1) sb.append(' ')
                pendingSpace = false
                sb.append(ch)
            } else {
                pendingSpace = true
            }
        }
        sb.append(' ')
        return sb.toString()
    }

    private fun String.hasAny(words: List<String>): Boolean = words.any { contains(" $it ") }

    private fun String.startsWithAny(prefixes: List<String>): Boolean =
        isNotEmpty() && prefixes.any { startsWith(it) }
}
