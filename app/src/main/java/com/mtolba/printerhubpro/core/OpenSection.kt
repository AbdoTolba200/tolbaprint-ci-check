package com.mtolba.printerhubpro.core

/**
 * 50.51: the section a launch shortcut asks the shell to open.
 *
 * A shortcut carries this as a string extra on the activity intent. It is normalised here, in one place, so a name the
 * shell does not know opens nothing rather than the wrong screen - the failure mode this row exists to prevent.
 *
 * Read before adding a case: the names are the Dart `AppSection` enum's own names (`scanCenter`, `dashboard`, ...).
 * They are not display text and they are not user input, so an unknown name is dropped, never guessed at.
 */
object OpenSection {
    const val EXTRA = "com.mtolba.printerhubpro.extra.OPEN_SECTION"

    /** The document scan centre. This is the one the scan shortcut uses. */
    const val SCAN_CENTER = "scanCenter"

    /**
     * The print flow's first step. Every print door opens here: the Quick Settings tile, the home-screen widget, the
     * Quick Print launcher shortcut, print-the-last-document, and a tolbaprint://printer link or NFC tag.
     */
    const val PRINT_SOURCE = "printSource"

    /** Every section a shortcut may ask for. Deliberately small: a shortcut exists for a journey, not a tour. */
    val KNOWN: Set<String> = setOf(SCAN_CENTER, PRINT_SOURCE, "dashboard", "discoveryResults", "savedPrinters")

    /** The requested section, or null when nothing usable was asked for. Null is "no request", not a default. */
    fun normalize(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() && it in KNOWN }
}
