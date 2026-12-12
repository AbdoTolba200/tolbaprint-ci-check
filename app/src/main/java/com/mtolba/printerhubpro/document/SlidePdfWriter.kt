package com.mtolba.printerhubpro.document

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream

/**
 * Puts the rendered slides into one PDF, one page per slide. Row 8.55, patch 1c.
 *
 * Two halves, because they can only be witnessed in two different places:
 *  - [compose] is the composition: one page per slide, in deck order, each page the slide's own size in points, each
 *    page carrying the bitmap [SlideRenderer.renderSlide] gave the PNGs. No PDF writer is involved, so a JVM test
 *    can witness it.
 *  - [write] emits that composition through android.graphics.pdf.PdfDocument, which is the right carrier on a device
 *    (native, no dependency) and has no native document at all under Robolectric. The file it produces - opens, has
 *    that many pages, each carrying its image - is witnessed by an instrumented test, not here.
 *
 * The page is the bitmap the PNGs come from, drawn into a page of the slide's own size in points, so the PDF cannot
 * disagree with the PNGs: there is one drawing path. A page that was approximate stays approximate here, band and
 * all, because the band is in the pixels.
 */
object SlidePdfWriter {

    const val FILE_NAME = "deck.pdf"

    /** One page as it will be emitted: the slide's own size in points and the bitmap the PNGs come from. */
    data class Page(val number: Int, val widthPt: Int, val heightPt: Int, val bitmap: Bitmap, val gaps: List<String>)

    data class Result(val ok: Boolean, val file: File?, val pages: Int, val gaps: List<List<String>>, val code: String)

    /** The deck as pages, or the reason it is not a deck. Carries bitmaps, so a caller that composes must recycle them. */
    sealed interface Composition {
        data class Pages(val pages: List<Page>) : Composition
        data class Refused(val code: String) : Composition
    }

    /**
     * What the deck becomes, with no PDF writer in the way: one page per slide, in deck order, each page the slide's
     * own size in points, each page carrying the same bitmap the PNGs came from.
     */
    fun compose(deckBytes: ByteArray): Composition {
        val deck = when (val parsed = PptxSlideGeometryParser.parse(deckBytes)) {
            is SlideGeometry.Failed -> return Composition.Refused(parsed.reason)
            is SlideGeometry.Deck -> parsed
        }
        val pages = ArrayList<Page>(deck.slides.size)
        for ((index, slide) in deck.slides.withIndex()) {
            val widthPt = (slide.widthEmu / SlideRect.EMU_PER_POINT).toInt().coerceAtLeast(1)
            val heightPt = (slide.heightEmu / SlideRect.EMU_PER_POINT).toInt().coerceAtLeast(1)
            val rendered = SlideRenderer.renderSlide(slide)
            pages.add(Page(index + 1, widthPt, heightPt, rendered.bitmap, rendered.gaps))
        }
        return Composition.Pages(pages)
    }

    /**
     * Row 8.55: the entry point the print path calls, and the only one it needs.
     *
     * A deck's bytes in, an assembled PDF out, one page per slide in deck order - or a [Result] whose `code` says why
     * it refused, in which case no file is named and the caller must keep saying, in the app's own words, that the
     * slides are printed as text and not as images. Nothing here is the caller's to know: not page sizes, not
     * bitmaps, not the output name.
     */
    fun convertForPrint(
        deckBytes: ByteArray,
        outDir: File = SlideRenderer.outputDir(),
    ): Result = write(deckBytes, File(outDir, FILE_NAME))

    fun write(deckBytes: ByteArray, outFile: File = File(SlideRenderer.outputDir(), FILE_NAME)): Result {
        val pages = when (val composed = compose(deckBytes)) {
            is Composition.Refused -> return Result(false, null, 0, emptyList(), composed.code)
            is Composition.Pages -> composed.pages
        }
        val parent = outFile.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
            pages.forEach { it.bitmap.recycle() }
            return Result(false, null, 0, emptyList(), "OUT_DIR_UNWRITABLE")
        }

        val document = PdfDocument()
        val gaps = ArrayList<List<String>>(pages.size)
        try {
            for (page in pages) {
                gaps.add(page.gaps)
                val info = PdfDocument.PageInfo.Builder(page.widthPt, page.heightPt, page.number).create()
                val target = document.startPage(info)
                target.canvas.drawBitmap(
                    page.bitmap,
                    null,
                    RectF(0f, 0f, page.widthPt.toFloat(), page.heightPt.toFloat()),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
                document.finishPage(target)
                page.bitmap.recycle()
            }
            FileOutputStream(outFile).use { out -> document.writeTo(out) }
        } finally {
            document.close()
        }
        return Result(true, outFile, pages.size, gaps, "OK")
    }
}
