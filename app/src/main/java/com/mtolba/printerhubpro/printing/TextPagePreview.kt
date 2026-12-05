package com.mtolba.printerhubpro.printing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Spec §8.2/§8.3: a thumbnail of one laid-out text page.
 *
 * It draws what [TolbaPrintDocumentAdapter] draws: the same lines, the same left margin, the same
 * line height, 12 pt black text on white. It shows the document's text only; the original file's fonts,
 * tables and images are not drawn, and the caller says so.
 */
object TextPagePreview {

    /** Pixel size of the thumbnail for a page of [pageWidth] x [pageHeight] points. */
    fun sizeFor(pageWidth: Int, pageHeight: Int, maxWidthPx: Int): Pair<Int, Int> {
        val width = max(maxWidthPx, 1)
        val height = max((width.toLong() * pageHeight / max(pageWidth, 1)).toInt(), 1)
        return width to height
    }

    /** The Paint the adapter and the preview both measure and draw with. */
    fun textPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TextPageLayout.FONT_SIZE_PT
        color = Color.BLACK
    }

    /** Page numbers are 1-based. A page outside the layout is an error, never a blank bitmap. */
    fun render(layout: TolbaPrintDocumentAdapter.PreviewLayout, page: Int, maxWidthPx: Int): Bitmap {
        require(layout.ok) { "No text pages to draw." }
        require(page in 1..layout.pages.size) { "Page $page is outside 1..${layout.pages.size}" }
        val (width, height) = sizeFor(layout.pageWidth, layout.pageHeight, maxWidthPx)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.scale(width.toFloat() / layout.pageWidth, height.toFloat() / layout.pageHeight)
        val paint = textPaint()
        var y = layout.marginTop.toFloat() + layout.lineHeight
        layout.pages[page - 1].forEach { line ->
            canvas.drawText(line.ifBlank { " " }, layout.marginLeft.toFloat(), y, paint)
            y += layout.lineHeight
        }
        return bitmap
    }
}
