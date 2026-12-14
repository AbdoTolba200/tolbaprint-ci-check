package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.model.PaperSize

/**
 * Row 8.39: the paper a handout sheet is drawn on, in PostScript points, from the size the print job carries.
 *
 * [SlidePdfWriter.compose] draws the grid itself, so it needs the sheet's size before the job is built - and the
 * size the person chose is [PaperSize], a name, not a measurement. This is the one place that turns the name into
 * points, and it answers null for a size it does not know instead of guessing: a handout drawn on paper the person
 * did not choose is worse than a refusal he can read, and [SlidePdfWriter] already refuses a handout without paper.
 *
 * The sizes are the portrait dimensions. Which way the sheet lies is not decided here: [SlidePdfWriter.compose]
 * follows the deck's own orientation, so a landscape deck gets a landscape sheet from the same entry.
 */
object SlidePaper {

    fun pointsFor(size: PaperSize): SlidePdfWriter.Sheet? = when (size) {
        PaperSize.A3 -> SlidePdfWriter.Sheet(842, 1191)
        PaperSize.A4 -> SlidePdfWriter.Sheet(595, 842)
        PaperSize.A5 -> SlidePdfWriter.Sheet(420, 595)
        PaperSize.A6 -> SlidePdfWriter.Sheet(298, 420)
        PaperSize.B5 -> SlidePdfWriter.Sheet(499, 709)
        PaperSize.JIS_B5 -> SlidePdfWriter.Sheet(516, 729)
        PaperSize.LETTER -> SlidePdfWriter.Sheet(612, 792)
        PaperSize.LEGAL -> SlidePdfWriter.Sheet(612, 1008)
        // Ledger and tabloid are the same sheet in two orientations; compose turns it to the deck's.
        PaperSize.LEDGER -> SlidePdfWriter.Sheet(792, 1224)
        PaperSize.TABLOID -> SlidePdfWriter.Sheet(792, 1224)
        PaperSize.UNKNOWN -> null
    }
}
