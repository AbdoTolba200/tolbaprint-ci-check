package com.mtolba.printerhubpro.office

/**
 * What a page will look like, decided without drawing anything.
 *
 * This is the half of the renderer that can be tested on a plain JVM: a plan is pages of positioned
 * text lines and cell frames, in points, with no android.graphics anywhere in it. The painter in the
 * next slice only walks a plan and paints it, so the decisions a person would notice (where a column
 * starts, whether a header row came back on the second page, where an explicit break fell) are
 * provable without a device.
 *
 * A line is a list of [PlannedSpan]s rather than one string with one style, because a line of a real
 * document mixes them: a bold word, a larger word, an Arabic phrase beside a Latin one. The painter
 * hands the whole line to one text layout, which is what keeps the platform's shaping and its
 * bidirectional ordering across the style changes. Painting each span separately would reorder each
 * run on its own and put the words in the wrong places.
 *
 * [TextMetrics] is the one thing the plan cannot know by itself: how wide a string is. The platform
 * answers that in production with the same text layout that will paint the line, and a test answers
 * it with a fixed width per character, which is what makes the arithmetic checkable.
 */
interface TextMetrics {
    fun widthPt(text: String, sizePt: Float, bold: Boolean): Float

    fun lineHeightPt(sizePt: Float): Float
}

/** One run of text with the style it carries. */
data class PlannedSpan(
    val text: String,
    val sizePt: Float,
    val bold: Boolean,
    val italic: Boolean
)

data class PlannedLine(
    val xPt: Float,
    val yPt: Float,
    val widthPt: Float,
    val spans: List<PlannedSpan>
) {
    /** The line as one string, in the order the spans were laid out. */
    val text: String get() = spans.joinToString("") { it.text }

    /** The largest size on the line: what its box is measured from. */
    val sizePt: Float get() = spans.maxOfOrNull { it.sizePt } ?: 11f

    val bold: Boolean get() = spans.any { it.bold }

    val italic: Boolean get() = spans.any { it.italic }
}

/** A cell's box on the page. [header] marks a row that is repeating a table's header. */
data class PlannedFrame(
    val xPt: Float,
    val yPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val header: Boolean
)

data class PlannedPage(
    val widthPt: Float,
    val heightPt: Float,
    val lines: List<PlannedLine>,
    val frames: List<PlannedFrame>
) {
    val text: String get() = lines.joinToString(" ") { it.text }
}

data class PagePlan(val pages: List<PlannedPage>, val notes: List<DocxNote>) {
    /** Every line on every page, in reading order, for a test that wants to ask about content. */
    fun lines(): List<PlannedLine> = pages.flatMap { it.lines }
}
