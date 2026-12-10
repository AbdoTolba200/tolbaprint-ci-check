package com.mtolba.printerhubpro.document

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream

/**
 * Draws a slide into a bitmap and writes one PNG per slide. Row 8.55, patch 1b.
 *
 * It draws only what [SlideGeometry] understood: a box, a solid fill, paragraphs and runs. Three things it cannot
 * draw yet, and each is marked on the page rather than left silently blank:
 *  - a picture: the model keeps a relationship id, and resolving that to bytes out of the zip is not done here;
 *  - a group, a table or a chart frame: the text it carried is drawn, the shape itself is not;
 *  - a shape whose geometry lives in the slide layout: it is placed in a fallback box under the mark. Reading the
 *    layout chain is named as still missing, not guessed at.
 *
 * The output directory comes from the system property [OUT_DIR_PROPERTY], so a CI step can point it at a directory
 * it uploads, and [outputDir] is the one place that reads it.
 */
object SlideRenderer {

    const val OUT_DIR_PROPERTY = "tolba.slide.render.outDir"
    const val DEFAULT_SCALE = 2f

    private const val MARGIN_PT = 24f
    private const val FALLBACK_SIZE_PT = 18f
    private const val LINE_FACTOR = 1.25f
    private const val MARK_BAND_PT = 22f
    private const val MARK_COLOR = 0xFFB06000.toInt()

    data class Page(
        val number: Int,
        val file: File,
        val approximate: Boolean,
        val unmodelled: List<String>,
    )

    data class Result(val ok: Boolean, val pages: List<Page>, val code: String)

    fun outputDir(): File = File(System.getProperty(OUT_DIR_PROPERTY) ?: "build/slide-render")

    /**
     * One PNG per slide, in deck order, named slide-01.png and so on. Returns what each page lost, so a caller can
     * say it in a log instead of claiming the deck was drawn.
     */
    fun render(deckBytes: ByteArray, outDir: File = outputDir(), scale: Float = DEFAULT_SCALE): Result {
        val deck = when (val parsed = PptxSlideGeometryParser.parse(deckBytes)) {
            is SlideGeometry.Failed -> return Result(false, emptyList(), parsed.reason)
            is SlideGeometry.Deck -> parsed
        }
        if (!outDir.isDirectory && !outDir.mkdirs()) return Result(false, emptyList(), "OUT_DIR_UNWRITABLE")

        val pages = ArrayList<Page>(deck.slides.size)
        for ((index, slide) in deck.slides.withIndex()) {
            val rendered = renderSlide(slide, scale)
            val file = File(outDir, "slide-%02d.png".format(index + 1))
            FileOutputStream(file).use { out -> rendered.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            rendered.bitmap.recycle()
            pages.add(Page(slide.number, file, rendered.gaps.isNotEmpty(), rendered.gaps))
        }
        return Result(true, pages, "OK")
    }

    /** One slide as pixels, plus what it lost. The PDF carrier uses this, so both paths draw the same page. */
    internal fun renderSlide(slide: SlidePage, scale: Float = DEFAULT_SCALE): RenderedSlide {
        val width = px(slide.widthEmu, scale)
        val height = px(slide.heightEmu, scale)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val gaps = ArrayList<String>(slide.unmodelled)
        val pictures = slide.shapes.count { it is SlideShape.Picture }
        if (pictures > 0) gaps.add("$pictures picture(s) not drawn: media parts are not resolved yet")
        drawSlide(Canvas(bitmap), slide, scale, width, height, gaps.isNotEmpty())
        return RenderedSlide(bitmap, gaps)
    }

    internal data class RenderedSlide(val bitmap: Bitmap, val gaps: List<String>)

    private fun px(emu: Int, scale: Float): Int = (emu / SlideRect.EMU_PER_POINT * scale).toInt().coerceAtLeast(1)

    internal fun drawSlide(canvas: Canvas, slide: SlidePage, scale: Float, width: Int, height: Int, marked: Boolean) {
        canvas.drawColor(Color.WHITE)
        var fallbackTop = MARGIN_PT * scale
        for (shape in slide.shapes) {
            val explicit = shape.rect.widthEmu > 0 && shape.rect.heightEmu > 0
            when (shape) {
                is SlideShape.Text -> {
                    val box = if (explicit) boxOf(shape.rect, scale) else null
                    val rect = box ?: fallbackBox(canvas, shape.paragraphs, scale, width, fallbackTop).also { fallbackTop = it.bottom }
                    shape.fillArgb?.let { fill -> canvas.drawRect(rect, Paint().apply { color = fill }) }
                    drawParagraphs(canvas, shape.paragraphs, rect, scale)
                }
                is SlideShape.Picture -> {
                    val rect = if (explicit) boxOf(shape.rect, scale) else RectF(MARGIN_PT * scale, fallbackTop, width - MARGIN_PT * scale, fallbackTop + 120f * scale)
                    fallbackTop = maxOf(fallbackTop, rect.bottom + 8f * scale)
                    drawMissingBox(canvas, rect, scale, "picture")
                }
                is SlideShape.Unmodelled -> {
                    val rect = if (explicit) boxOf(shape.rect, scale) else fallbackBox(canvas, shape.paragraphs, scale, width, fallbackTop).also { fallbackTop = it.bottom }
                    drawMissingBox(canvas, rect, scale, shape.why)
                    drawParagraphs(canvas, shape.paragraphs, rect, scale)
                }
            }
        }
        if (marked) drawApproximateMark(canvas, scale, width, height)
    }

    private fun boxOf(rect: SlideRect, scale: Float) =
        RectF(rect.leftPt * scale, rect.topPt * scale, (rect.leftPt + rect.widthPt) * scale, (rect.topPt + rect.heightPt) * scale)

    /** Where a shape goes when the file gave it no geometry: full width, in reading order under what came before. */
    private fun fallbackBox(canvas: Canvas, paragraphs: List<SlideParagraph>, scale: Float, width: Int, top: Float): RectF {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = FALLBACK_SIZE_PT * scale }
        val lines = paragraphs.sumOf { p -> if (p.text.isEmpty()) 1 else wrapped(p.text, paint, width - 2 * MARGIN_PT * scale).size }
        val height = maxOf(1, lines) * FALLBACK_SIZE_PT * LINE_FACTOR * scale
        return RectF(MARGIN_PT * scale, top, width - MARGIN_PT * scale, top + height)
    }

    private fun drawParagraphs(canvas: Canvas, paragraphs: List<SlideParagraph>, rect: RectF, scale: Float) {
        var y = rect.top
        for (paragraph in paragraphs) {
            val size = paragraph.runs.mapNotNull { it.sizePt }.maxOrNull() ?: FALLBACK_SIZE_PT
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size * scale
                color = paragraph.runs.firstOrNull { it.colorArgb != null }?.colorArgb ?: Color.BLACK
                textAlign = when (paragraph.align) {
                    SlideAlign.CENTER -> Paint.Align.CENTER
                    SlideAlign.RIGHT -> Paint.Align.RIGHT
                    else -> Paint.Align.LEFT
                }
            }
            val x = when (paragraph.align) {
                SlideAlign.CENTER -> rect.centerX()
                SlideAlign.RIGHT -> rect.right - 4f * scale
                else -> rect.left + 4f * scale
            }
            val lineHeight = size * LINE_FACTOR * scale
            for (line in wrapped(paragraph.text, paint, rect.width() - 8f * scale)) {
                y += lineHeight
                if (y > rect.bottom) return
                canvas.drawText(line, x, y - (lineHeight - size * scale), paint)
            }
        }
    }

    /** Word wrap by measured width. A single word longer than the box is kept whole rather than cut to nothing. */
    private fun wrapped(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isEmpty()) return listOf("")
        val out = ArrayList<String>()
        val current = StringBuilder()
        for (word in text.split(' ')) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth || current.isEmpty()) {
                current.setLength(0)
                current.append(candidate)
            } else {
                out.add(current.toString())
                current.setLength(0)
                current.append(word)
            }
        }
        out.add(current.toString())
        return out
    }

    /**
     * A shape the renderer cannot draw: the box it occupies, plus a tab on the box's border naming what it is. The tab
     * sits outside the box - above its top edge when there is room, under its bottom edge when there is not - so the
     * name never lands in the space the shape's own text occupies.
     */
    private fun drawMissingBox(canvas: Canvas, rect: RectF, scale: Float, why: String) {
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * scale
            color = Color.argb(120, 176, 96, 0)
        }
        canvas.drawRect(rect, border)

        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11f * scale
            color = Color.WHITE
        }
        val padX = 4f * scale
        val tabHeight = 14f * scale
        val tabWidth = label.measureText(why) + 2 * padX
        val tab = if (rect.top >= tabHeight) {
            RectF(rect.left, rect.top - tabHeight, rect.left + tabWidth, rect.top)
        } else {
            RectF(rect.left, rect.bottom, rect.left + tabWidth, rect.bottom + tabHeight)
        }
        canvas.drawRect(tab, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MARK_COLOR })
        canvas.drawText(why, tab.left + padX, tab.bottom - tabHeight / 4f, label)
    }

    /** The mark: a band that says the page is not exact. Drawn whenever the page lost anything. */
    private fun drawApproximateMark(canvas: Canvas, scale: Float, width: Int, height: Int) {
        val bandTop = height - MARK_BAND_PT * scale
        canvas.drawRect(
            RectF(0f, bandTop, width.toFloat(), height.toFloat()),
            Paint().apply { color = Color.argb(28, 176, 96, 0) },
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12f * scale
            color = MARK_COLOR
        }
        canvas.drawText("≈ approximate", 8f * scale, height - 7f * scale, paint)
    }
}
