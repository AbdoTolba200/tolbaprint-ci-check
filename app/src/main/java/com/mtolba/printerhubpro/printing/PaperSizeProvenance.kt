package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PaperSize
import java.util.Locale

/** Where the paper size in the print setup came from. Spec 8.30. */
enum class PaperSizeProvenance {
    /** The printer answered with this size as its own default (IPP media-default). */
    PRINTER_SAID,

    /** A size the printer listed as supported, chosen here or kept from the user's own choice. */
    CHOSEN_FROM_REPORTED,

    /** The printer listed no sizes, so nothing here came from it. */
    NOT_REPORTED
}

data class PaperSizeChoice(val size: PaperSize, val provenance: PaperSizeProvenance)

/**
 * One table for turning a reported media token into a paper size. Both the supported list and the
 * printer's reported default go through it, so a printer whose default maps here is the same size
 * in both places.
 */
fun paperSizeFromReportedToken(token: String): PaperSize? {
    val t = token.trim().lowercase(Locale.US)
    if (t.isEmpty()) return null
    return when {
        t.contains("a4") || t.contains("iso_a4") -> PaperSize.A4
        t.contains("letter") || t.contains("na_letter") -> PaperSize.LETTER
        t.contains("legal") || t.contains("na_legal") -> PaperSize.LEGAL
        t.contains("a5") || t.contains("iso_a5") -> PaperSize.A5
        else -> null
    }
}

/**
 * The paper size the setup starts on, with where it came from.
 *
 * The rule is the one this app already followed, with the printer's own default in the one place
 * that was previously an arbitrary pick: keep the current size when the printer lists it, otherwise
 * take the printer's reported default, otherwise the first size the printer listed, otherwise keep
 * the current size. Only the second step can ever be called the printer's default, and it only
 * happens when the IPP answer carried one - a size is never labelled PRINTER_SAID because it was
 * first in a list.
 */
fun resolvePaperSizeChoice(
    current: PaperSize,
    reported: List<PaperSize>,
    printerDefault: PaperSize?
): PaperSizeChoice = when {
    current in reported -> PaperSizeChoice(current, PaperSizeProvenance.CHOSEN_FROM_REPORTED)
    printerDefault != null -> PaperSizeChoice(printerDefault, PaperSizeProvenance.PRINTER_SAID)
    reported.isNotEmpty() -> PaperSizeChoice(reported.first(), PaperSizeProvenance.CHOSEN_FROM_REPORTED)
    else -> PaperSizeChoice(current, PaperSizeProvenance.NOT_REPORTED)
}
