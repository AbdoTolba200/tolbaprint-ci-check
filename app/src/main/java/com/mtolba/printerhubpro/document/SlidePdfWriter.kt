package com.mtolba.printerhubpro.document

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream

/**
 * Puts the rendered slides into one PDF, one page per slide. Row 8.55, patch 1c.
 *
 * The page is the bitmap [SlideRenderer.renderSlide] produced, drawn into a page of the slide's own size in points,
 * so the PDF cannot disagree with the PNGs: there is one drawing path and this file only carries its result. A page
 * that was approximate stays approximate here, band and all, because the band is in the pixels.
 */
object SlidePdfWriter {

    const val FILE_NAME = "deck.pdf"

    data class Result(val ok: Boolean, val file: File?, val pages: Int, val gaps: List<List<String>>, val code: String)

    fun write(deckBytes: ByteArray, outFile: File = File(SlideRenderer.outputDir(), FILE_NAME)): Result {
        val deck = when (val parsed = PptxSlideGeometryParser.parse(deckBytes)) {
            is SlideGeometry.Failed -> return Result(false, null, 0, emptyList(), parsed.reason)
            is SlideGeometry.Deck -> parsed
        }
        val parent = outFile.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
            return Result(false, null, 0, emptyList(), "OUT_DIR_UNWRITABLE")
        }

        val document = PdfDocument()
        val gaps = ArrayList<List<String>>(deck.slides.size)
        try {
            for ((index, slide) in deck.slides.withIndex()) {
                val widthPt = (slide.widthEmu / SlideRect.EMU_PER_POINT).toInt().coerceAtLeast(1)
                val heightPt = (slide.heightEmu / SlideRect.EMU_PER_POINT).toInt().coerceAtLeast(1)
                val rendered = SlideRenderer.renderSlide(slide)
                gaps.add(rendered.gaps)
                val info = PdfDocument.PageInfo.Builder(widthPt, heightPt, index + 1).create()
                val page = document.startPage(info)
                page.canvas.drawBitmap(
                    rendered.bitmap,
                    null,
                    RectF(0f, 0f, widthPt.toFloat(), heightPt.toFloat()),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
                document.finishPage(page)
                rendered.bitmap.recycle()
            }
            FileOutputStream(outFile).use { out -> document.writeTo(out) }
        } finally {
            document.close()
        }
        return Result(true, outFile, deck.slides.size, gaps, "OK")
    }
}
