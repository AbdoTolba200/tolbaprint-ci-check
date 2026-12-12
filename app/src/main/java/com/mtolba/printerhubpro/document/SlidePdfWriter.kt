package com.mtolba.printerhubpro.document

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream

/**
 * The rendered slides as one PDF. Row 8.55, patch 1c; row 8.39 for several slides on a sheet.
 *
 * Two halves, because they can only be witnessed in two different places:
 *  - [compose] is the composition: the pages, in deck order, each page the slide's own size in points, each page
 *    carrying the bitmap [SlideRenderer.renderSlide] gave the PNGs. No PDF writer is involved, so a JVM test can
 *    witness it.
 *  - [write] emits that composition through android.graphics.pdf.PdfDocument, which is the right carrier on a device
 *    (native, no dependency) and has no native document at all under Robolectric. The file it produces - opens, has
 *    that many pages, each carrying its image - is witnessed by an instrumented test, not here.
 *
 * Row 8.39, several slides on one sheet: [perSheet] 2, 4, 6 or 9 lays the slides out in the grid
 * [SlideSheetLayout] defines, on the paper the print job already chose. The grid is drawn here rather than asked of
 * the printer, because printer n-up is a capability most devices do not report and the ones that do implement it
 * differently. Any other count is refused with a code: rounding 3 up to 4 would print a layout nobody asked for.
 *
 * [perSheet] 1 is the 8.55 path and is untouched: one page per slide, each page the slide's own size, the bitmap
 * filling it. A deck printed as slides is not a handout, and the two are different products.
 */
object SlidePdfWriter {

    const val FILE_NAME = "deck.pdf"

    /** The paper a sheet is laid out on, in points. [widthPt] x [heightPt] as the job chose it. */
    data class Sheet(val widthPt: Int, val heightPt: Int)

    /** One slide drawn on a page: which slide, its pixels, and the rectangle it occupies on the page. */
    data class PageCell(
        val slideNumber: Int,
        val bitmap: Bitmap,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    )

    /** One page as it will be emitted: its size in points and the slides drawn on it, in order. */
    data class Page(
        val number: Int,
        val widthPt: Int,
        val heightPt: Int,
        val cells: List<PageCell>,
        val gaps: List<String>,
    )

    data class Result(val ok: Boolean, val file: File?, val pages: Int, val gaps: List<List<String>>, val code: String)

    /** The deck as pages, or the reason it is not a deck. Carries bitmaps, so a caller that composes must recycle them. */
    sealed interface Composition {
        data class Pages(val pages: List<Page>) : Composition
        data class Refused(val code: String) : Composition
    }

    /**
     * What the deck becomes, with no PDF writer in the way.
     *
     * [perSheet] 1 is the slide print: one page per slide, each page the slide's own size, the bitmap filling it.
     * [perSheet] 2, 4, 6 or 9 is the handout: the slides in the grid [SlideSheetLayout] defines, on [sheet], with
     * each slide kept at its own proportions inside its cell and centred there - a slide is never stretched to fill a
     * cell. The sheet's orientation follows the deck, so a landscape deck gets a landscape sheet from the same paper
     * size the person chose. Anything else is refused rather than rounded.
     *
     * Hidden slides are not filtered here: the writer prints the deck it is given, and choosing which slides print is
     * [SlideSheetLayout.selection]'s job, done by the caller before the bytes reach this file.
     */
    fun compose(deckBytes: ByteArray, perSheet: Int = 1, sheet: Sheet? = null): Composition {
        val deck = when (val parsed = PptxSlideGeometryParser.parse(deckBytes)) {
            is SlideGeometry.Failed -> return Composition.Refused(parsed.reason)
            is SlideGeometry.Deck -> parsed
        }
        return composeDeck(deck, perSheet, sheet, SlidePictures.bySlide(deckBytes))
    }

    /** [compose] once the bytes are already a deck. Separated so the layout can be witnessed without a zip. */
    internal fun composeDeck(
        deck: SlideGeometry.Deck,
        perSheet: Int = 1,
        sheet: Sheet? = null,
        pictures: Map<Int, Map<String, ByteArray?>> = emptyMap(),
    ): Composition {
        if (perSheet == 1) return Composition.Pages(onePagePerSlide(deck, pictures))
        if (perSheet !in SlideSheetLayout.ALLOWED_PER_SHEET) return Composition.Refused("PER_SHEET_NOT_OFFERED")
        val paper = sheet ?: return Composition.Refused("SHEET_REQUIRED")
        val landscape = deck.widthEmu > deck.heightEmu
        val grid = SlideSheetLayout.grid(perSheet, landscape) ?: return Composition.Refused("PER_SHEET_NOT_OFFERED")
        val sheetWidth = if (landscape) paper.heightPt else paper.widthPt
        val sheetHeight = if (landscape) paper.widthPt else paper.heightPt
        if (sheetWidth <= 0 || sheetHeight <= 0) return Composition.Refused("SHEET_INVALID")

        val groups = SlideSheetLayout.sheets(deck.slides.map { it.number }, perSheet)
            ?: return Composition.Refused("PER_SHEET_NOT_OFFERED")
        val byNumber = deck.slides.associateBy { it.number }
        val pages = ArrayList<Page>(groups.size)
        for ((index, group) in groups.withIndex()) {
            val cells = ArrayList<PageCell>(group.size)
            val gaps = ArrayList<String>()
            for ((slot, number) in group.withIndex()) {
                val slide = byNumber[number] ?: continue
                val rendered = SlideRenderer.renderSlide(slide, pictures = pictures[number].orEmpty())
                gaps.addAll(rendered.gaps.map { "slide $number: $it" })
                val column = slot % grid.columns
                val row = slot / grid.columns
                val cellLeft = column * (sheetWidth.toFloat() / grid.columns)
                val cellTop = row * (sheetHeight.toFloat() / grid.rows)
                val cellWidth = sheetWidth.toFloat() / grid.columns
                val cellHeight = sheetHeight.toFloat() / grid.rows
                cells.add(fit(rendered.bitmap, number, cellLeft, cellTop, cellWidth, cellHeight))
            }
            pages.add(Page(index + 1, sheetWidth, sheetHeight, cells, gaps))
        }
        return Composition.Pages(pages)
    }

    /** One page per slide, the bitmap filling the page: the 8.55 composition, unchanged. */
    private fun onePagePerSlide(
        deck: SlideGeometry.Deck,
        pictures: Map<Int, Map<String, ByteArray?>> = emptyMap(),
    ): List<Page> {
        val pages = ArrayList<Page>(deck.slides.size)
        for ((index, slide) in deck.slides.withIndex()) {
            val widthPt = (slide.widthEmu / SlideRect.EMU_PER_POINT).toInt().coerceAtLeast(1)
            val heightPt = (slide.heightEmu / SlideRect.EMU_PER_POINT).toInt().coerceAtLeast(1)
            val rendered = SlideRenderer.renderSlide(slide, pictures = pictures[slide.number].orEmpty())
            pages.add(
                Page(
                    number = index + 1,
                    widthPt = widthPt,
                    heightPt = heightPt,
                    cells = listOf(
                        PageCell(slide.number, rendered.bitmap, 0f, 0f, widthPt.toFloat(), heightPt.toFloat())
                    ),
                    gaps = rendered.gaps,
                )
            )
        }
        return pages
    }

    /** The bitmap centred inside its cell at its own proportions. Never stretched, never cropped. */
    private fun fit(bitmap: Bitmap, slideNumber: Int, left: Float, top: Float, width: Float, height: Float): PageCell {
        val bitmapWidth = bitmap.width.coerceAtLeast(1)
        val bitmapHeight = bitmap.height.coerceAtLeast(1)
        val scale = minOf(width / bitmapWidth, height / bitmapHeight)
        val drawnWidth = bitmapWidth * scale
        val drawnHeight = bitmapHeight * scale
        val offsetLeft = left + (width - drawnWidth) / 2f
        val offsetTop = top + (height - drawnHeight) / 2f
        return PageCell(
            slideNumber = slideNumber,
            bitmap = bitmap,
            left = offsetLeft,
            top = offsetTop,
            right = offsetLeft + drawnWidth,
            bottom = offsetTop + drawnHeight,
        )
    }

    /**
     * Row 8.55: the entry point the print path calls, and the only one it needs.
     *
     * A deck's bytes in, an assembled PDF out - or a [Result] whose `code` says why it refused, in which case no file
     * is named and the caller must keep saying, in the app's own words, that the slides are printed as text and not as
     * images. Nothing here is the caller's to know: not page sizes, not bitmaps, not the output name.
     *
     * [perSheet] and [sheet] default to the slide print, so the call site that existed before row 8.39 keeps working
     * unchanged; a handout passes its own count and the paper the job chose.
     */
    fun convertForPrint(
        deckBytes: ByteArray,
        outDir: File = SlideRenderer.outputDir(),
        perSheet: Int = 1,
        sheet: Sheet? = null,
    ): Result = write(deckBytes, File(outDir, FILE_NAME), perSheet, sheet)

    fun write(
        deckBytes: ByteArray,
        outFile: File = File(SlideRenderer.outputDir(), FILE_NAME),
        perSheet: Int = 1,
        sheet: Sheet? = null,
    ): Result {
        val pages = when (val composed = compose(deckBytes, perSheet, sheet)) {
            is Composition.Refused -> return Result(false, null, 0, emptyList(), composed.code)
            is Composition.Pages -> composed.pages
        }
        val parent = outFile.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
            pages.forEach { page -> page.cells.forEach { it.bitmap.recycle() } }
            return Result(false, null, 0, emptyList(), "OUT_DIR_UNWRITABLE")
        }

        val document = PdfDocument()
        val gaps = ArrayList<List<String>>(pages.size)
        try {
            for (page in pages) {
                gaps.add(page.gaps)
                val info = PdfDocument.PageInfo.Builder(page.widthPt, page.heightPt, page.number).create()
                val target = document.startPage(info)
                for (cell in page.cells) {
                    target.canvas.drawBitmap(
                        cell.bitmap,
                        null,
                        RectF(cell.left, cell.top, cell.right, cell.bottom),
                        Paint(Paint.FILTER_BITMAP_FLAG),
                    )
                }
                document.finishPage(target)
                page.cells.forEach { it.bitmap.recycle() }
            }
            FileOutputStream(outFile).use { out -> document.writeTo(out) }
        } finally {
            document.close()
        }
        return Result(true, outFile, pages.size, gaps, "OK")
    }
}
