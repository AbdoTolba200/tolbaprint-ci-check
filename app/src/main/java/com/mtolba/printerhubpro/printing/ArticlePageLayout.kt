package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.network.ReaderLayout
import kotlin.math.roundToInt

/**
 * 52.19: the geometry of one article page, decided once and away from Android.
 *
 * Before this, [ArticlePdfRenderer] carried the page as four constants - A4 in points, a 48pt margin, 20pt
 * for the title and 12pt for the body - so a [ReaderLayout] the person chose could not reach the paper. The
 * page box, the margins and the two type sizes now come from that layout through this class, and the
 * renderer only draws what it is handed.
 *
 * Why the arithmetic lives here rather than inside the renderer: `android.graphics.pdf.PdfDocument` cannot
 * start a page in a JVM test (ArabicRenderArtifactTest.kt:21), so anything left inside `render` could only be
 * checked by reading the source. These numbers can be asserted.
 *
 * Units: [ReaderLayout] is millimetres for the page and the margin and points for the type; a PDF page is
 * points (1/72 inch), so the millimetres are converted once, here, and never again.
 */
data class ArticlePageLayout(
    val widthPt: Int,
    val heightPt: Int,
    val marginPt: Float,
    val titleTypePt: Float,
    val bodyTypePt: Float
) {
    /** The box the text is laid out in: the page minus the margin on each side. */
    val textBoxWidthPt: Float get() = widthPt - 2f * marginPt
    val textBoxHeightPt: Float get() = heightPt - 2f * marginPt

    /**
     * The height an image takes when it is fitted into [boxWidthPt] keeping its own aspect, capped by the
     * room left on the page. Zero means it does not fit at all and the caller moves to the next page rather
     * than drawing a sliver.
     */
    fun imageHeightPt(sourceWidthPx: Int, sourceHeightPx: Int, boxWidthPt: Float, roomPt: Float): Float {
        if (sourceWidthPx <= 0 || sourceHeightPx <= 0) return 0f
        if (roomPt <= 0f) return 0f
        val scaled = boxWidthPt * sourceHeightPx / sourceWidthPx
        return if (scaled <= roomPt) scaled else roomPt
    }

    companion object {
        /** 1mm is 72/25.4 points; A4 is 210x297mm, which is where the old constants came from. */
        const val PT_PER_MM = 72f / 25.4f
        const val A4_HEIGHT_MM = 297

        /** The title is drawn at a fixed ratio above the body, so one type size moves both. */
        const val TITLE_RATIO = 1.7f

        /**
         * Null for a layout the engine would refuse anyway ([ReaderLayout.valid]): a page narrower than its
         * own margins has no text box, and rendering it would print a blank sheet.
         */
        fun forLayout(layout: ReaderLayout): ArticlePageLayout? {
            if (!layout.valid) return null
            return ArticlePageLayout(
                widthPt = (layout.pageWidthMm * PT_PER_MM).roundToInt(),
                heightPt = (A4_HEIGHT_MM * PT_PER_MM).roundToInt(),
                marginPt = layout.marginMm * PT_PER_MM,
                titleTypePt = layout.fontPt * TITLE_RATIO,
                bodyTypePt = layout.fontPt.toFloat()
            )
        }
    }
}
