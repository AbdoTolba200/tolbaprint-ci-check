package com.mtolba.printerhubpro.document

/** Spec 8.39: several slides on one sheet. The app draws the layout, so it does not depend on printer n-up. */
object SlideSheetLayout {
    val ALLOWED_PER_SHEET = listOf(1, 2, 4, 6, 9)

    data class Grid(val columns: Int, val rows: Int)

    /** Grid for [perSheet] slides on a sheet; null for a count this layout does not offer. */
    fun grid(perSheet: Int, landscapeSheet: Boolean): Grid? = when (perSheet) {
        1 -> Grid(1, 1)
        2 -> if (landscapeSheet) Grid(2, 1) else Grid(1, 2)
        4 -> Grid(2, 2)
        6 -> if (landscapeSheet) Grid(3, 2) else Grid(2, 3)
        9 -> Grid(3, 3)
        else -> null
    }

    /** Slides grouped per sheet, in order. Unknown [perSheet] returns null; nothing is guessed. */
    fun sheets(selectedSlides: List<Int>, perSheet: Int): List<List<Int>>? {
        if (perSheet !in ALLOWED_PER_SHEET) return null
        return selectedSlides.chunked(perSheet)
    }

    /** Slides to print: the user's choice, hidden slides excluded unless asked for. */
    fun selection(deck: List<SlideInfo>, chosen: Set<Int>?, includeHidden: Boolean): List<Int> =
        deck.filter { (chosen == null || it.number in chosen) && (includeHidden || !it.hidden) }.map { it.number }
}
