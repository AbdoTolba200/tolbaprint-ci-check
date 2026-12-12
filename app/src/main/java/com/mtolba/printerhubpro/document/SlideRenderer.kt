package com.mtolba.printerhubpro.document

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream

/**
 * Draws a slide into a bitmap and writes one PNG per slide. Row 8.55, patch 1b.
 *
 * It draws only what [SlideGeometry] understood: a box, a solid fill, paragraphs, runs, and now the pictures whose
 * relationship ids resolve to bytes in the deck (row 8.37.m). Two things it cannot draw yet, and each is marked on
 * the page rather than left silently blank:
 *  - a group, a table or a chart frame: the text it carried is drawn, the shape itself is not;
 *  - a shape whose geometry lives in the slide layout: it is placed in a fallback box under the mark. Reading the
 *    layout chain is named as still missing, not guessed at.
 *
 * A picture is drawn into its own box when the deck still carries its media part; when it does not, the box is marked
 * and the page's gap line says which of the two reasons it was, instead of one sentence covering every picture.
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

        val media = SlidePictures.bySlide(deckBytes)
        val pages = ArrayList<Page>(deck.slides.size)
        for ((index, slide) in deck.slides.withIndex()) {
            val rendered = renderSlide(slide, scale, media[slide.number].orEmpty())
            val file = File(outDir, "slide-%02d.png".format(index + 1))
            FileOutputStream(file).use { out -> rendered.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            rendered.bitmap.recycle()
            pages.add(Page(slide.number, file, rendered.gaps.isNotEmpty(), rendered.gaps))
        }
        return Result(true, pages, "OK")
    }

    /** One slide as pixels, plus what it lost. The PDF carrier uses this, so both paths draw the same page. */
    internal fun renderSlide(
        slide: SlidePage,
        scale: Float = DEFAULT_SCALE,
        pictures: Map<String, ByteArray?> = emptyMap(),
    ): RenderedSlide {
        val width = px(slide.widthEmu, scale)
        val height = px(slide.heightEmu, scale)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val gaps = ArrayList<String>(slide.unmodelled)
        val undrawn = undrawnPictures(slide, pictures)
        if (undrawn.isNotEmpty()) gaps.add(undrawn)
        drawSlide(Canvas(bitmap), slide, scale, width, height, gaps.isNotEmpty(), pictures)
        return RenderedSlide(bitmap, gaps)
    }

    /**
     * The picture shapes this page could not draw, counted by the reason, in one line. Empty when every picture on the
     * slide was drawn, which is the only case where the page is complete as far as its pictures go.
     */
    private fun undrawnPictures(slide: SlidePage, pictures: Map<String, ByteArray?>): String {
        var noRelationship = 0
        var mediaMissing = 0
        var unreadable = 0
        for (shape in slide.shapes) {
            if (shape !is SlideShape.Picture) continue
            val relId = shape.relId?.takeIf { it.isNotBlank() }
            if (relId == null || !pictures.containsKey(relId)) {
                noRelationship++
                continue
            }
            val bytes = pictures[relId]
            if (bytes == null) mediaMissing++ else if (!canDecode(bytes)) unreadable++
        }
        val parts = ArrayList<String>(3)
        if (noRelationship > 0) parts.add("$noRelationship picture(s) not drawn: the slide names no media part this deck holds")
        if (mediaMissing > 0) parts.add("$mediaMissing picture(s) not drawn: the deck no longer carries their media parts")
        if (unreadable > 0) parts.add("$unreadable picture(s) not drawn: their media parts are not an image this build can read")
        return parts.joinToString("; ")
    }

    private fun canDecode(bytes: ByteArray): Boolean = try {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null
    } catch (_: Throwable) {
        false
    }

    internal data class RenderedSlide(val bitmap: Bitmap, val gaps: List<String>)

    private fun px(emu: Int, scale: Float): Int = (emu / SlideRect.EMU_PER_POINT * scale).toInt().coerceAtLeast(1)

    internal fun drawSlide(
        canvas: Canvas,
        slide: SlidePage,
        scale: Float,
        width: Int,
        height: Int,
        marked: Boolean,
        pictures: Map<String, ByteArray?> = emptyMap(),
    ) {
        canvas.drawColor(Color.WHITE)
        val rects = layoutShapes(slide, scale, width)
        // Names are placed before anything is drawn, because where a name may go depends on the boxes around it.
        val tabs = tabsFor(slide.shapes, rects, scale, height)
        for ((index, shape) in slide.shapes.withIndex()) {
            val rect = rects[index]
            when (shape) {
                is SlideShape.Text -> {
                    shape.fillArgb?.let { fill -> canvas.drawRect(rect, Paint().apply { color = fill }) }
                    drawParagraphs(canvas, shape.paragraphs, rect, scale)
                }
                is SlideShape.Picture -> {
                    // The picture goes in its own box, fitted and centred the way the slide places it. A shape whose
                    // media part is gone keeps the marked box and its name tab, and the page's gap line says which
                    // reason it was. A picture that was drawn is not labelled as approximate: nothing about it was lost.
                    val bytes = shape.relId?.takeIf { it.isNotBlank() }?.let { pictures[it] }
                    val drawn = bytes != null && drawPicture(canvas, rect, bytes)
                    if (!drawn) {
                        drawMissingBox(canvas, rect, scale)
                        tabs[index]?.let { drawTab(canvas, it, scale) }
                    }
                }
                is SlideShape.Unmodelled -> {
                    drawMissingBox(canvas, rect, scale)
                    tabs[index]?.let { drawTab(canvas, it, scale) }
                    drawParagraphs(canvas, shape.paragraphs, rect, scale)
                }
            }
        }
        if (marked) drawApproximateMark(canvas, scale, width, height)
    }

    /** Every shape's box in document order, before anything is drawn: a name's placement depends on its neighbours. */
    private fun layoutShapes(slide: SlidePage, scale: Float, width: Int): List<RectF> {
        var fallbackTop = MARGIN_PT * scale
        return slide.shapes.map { shape ->
            val explicit = shape.rect.widthEmu > 0 && shape.rect.heightEmu > 0
            when (shape) {
                is SlideShape.Text ->
                    if (explicit) boxOf(shape.rect, scale)
                    else fallbackBox(shape.paragraphs, scale, width, fallbackTop).also { fallbackTop = it.bottom }
                is SlideShape.Picture -> {
                    val rect = if (explicit) boxOf(shape.rect, scale)
                    else RectF(MARGIN_PT * scale, fallbackTop, width - MARGIN_PT * scale, fallbackTop + 120f * scale)
                    fallbackTop = maxOf(fallbackTop, rect.bottom + 8f * scale)
                    rect
                }
                is SlideShape.Unmodelled ->
                    if (explicit) boxOf(shape.rect, scale)
                    else fallbackBox(shape.paragraphs, scale, width, fallbackTop).also { fallbackTop = it.bottom }
            }
        }
    }

    private data class Tab(val rect: RectF, val why: String)

    /**
     * Where each missing box's name goes, in this order and no other: the band above the box when no other shape
     * occupies it, then the band below it on the same terms, then the box's own top band when that band is already
     * empty of the box's own text. A box with none of the three gets no name at all - a gap that is written down here
     * rather than a name drawn over text, because a name over text tells a reader nothing. The content itself is never
     * moved to make room for a name.
     */
    private fun tabsFor(shapes: List<SlideShape>, rects: List<RectF>, scale: Float, height: Int): Map<Int, Tab> {
        val named = shapes.indices.filter { shapes[it] !is SlideShape.Text }
        val tabs = HashMap<Int, Tab>()
        val tabHeight = 14f * scale
        val padX = 4f * scale
        for (index in named) {
            val why = when (val shape = shapes[index]) {
                is SlideShape.Picture -> "picture"
                is SlideShape.Unmodelled -> shape.why
                else -> continue
            }
            val rect = rects[index]
            val tabWidth = measureLabel(why, scale) + 2 * padX
            // 51.59: every other shape's box is an obstacle, not only the other named ones. A tab that
            // only avoided named boxes could sit in the band above its own box when a *text* box was
            // flush there, and that band is the text box - so the name was drawn over text that is not
            // its group's. With every box counted, the three placements below are the only ones left:
            // above its own box in free space, below it in free space, or inside its own top band.
            val others = shapes.indices.filter { it != index }.map { rects[it] }
            fun free(candidate: RectF) = candidate.top >= 0f && candidate.bottom <= height.toFloat() &&
                others.none { RectF.intersects(it, candidate) }
            val above = RectF(rect.left, rect.top - tabHeight, rect.left + tabWidth, rect.top)
            val below = RectF(rect.left, rect.bottom, rect.left + tabWidth, rect.bottom + tabHeight)
            val inside = RectF(rect.left, rect.top, rect.left + tabWidth, rect.top + tabHeight)
            val tab = when {
                free(above) -> above
                free(below) -> below
                free(inside) && textStartsBelow(shapes[index], rect, scale, tabHeight) -> inside
                else -> null
            }
            if (tab != null) tabs[index] = Tab(tab, why)
        }
        return tabs
    }

    /** Whether the box's own first line begins below a band of [tabHeight] at its top edge. A picture has no text. */
    private fun textStartsBelow(shape: SlideShape, rect: RectF, scale: Float, tabHeight: Float): Boolean {
        val paragraphs = when (shape) {
            is SlideShape.Unmodelled -> shape.paragraphs
            else -> return true
        }
        if (paragraphs.none { it.text.isNotEmpty() }) return true
        val size = paragraphs.flatMap { p -> p.runs.mapNotNull { it.sizePt } }.maxOrNull() ?: FALLBACK_SIZE_PT
        // The first baseline is one line height below the top edge and the glyphs rise about four fifths of the size
        // above it, so that is where the box's text begins.
        val textTop = rect.top + size * LINE_FACTOR * scale - size * scale * 0.8f
        return textTop >= rect.top + tabHeight
    }

    private fun labelPaint(scale: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * scale
        color = Color.WHITE
    }

    private fun measureLabel(why: String, scale: Float) = labelPaint(scale).measureText(why)

    private fun drawTab(canvas: Canvas, tab: Tab, scale: Float) {
        val height = tab.rect.height()
        canvas.drawRect(tab.rect, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MARK_COLOR })
        canvas.drawText(tab.why, tab.rect.left + 4f * scale, tab.rect.bottom - height / 4f, labelPaint(scale))
    }


    private fun boxOf(rect: SlideRect, scale: Float) =
        RectF(rect.leftPt * scale, rect.topPt * scale, (rect.leftPt + rect.widthPt) * scale, (rect.topPt + rect.heightPt) * scale)

    /** Where a shape goes when the file gave it no geometry: full width, in reading order under what came before. */
    private fun fallbackBox(paragraphs: List<SlideParagraph>, scale: Float, width: Int, top: Float): RectF {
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
     * A shape the renderer cannot draw: the box it occupies. The name is drawn separately, by [drawTab], because where
     * it may go depends on the boxes around it.
     */
    /**
     * Draws one picture into the box the slide gives it, keeping its aspect ratio and centring it, and returns false
     * when the bytes are not an image this build can read. The box is the slide's, not the picture's: a picture that
     * does not fill it is centred inside it rather than stretched over it, because a stretched picture misreports the
     * shape of what is on the page.
     */
    private fun drawPicture(canvas: Canvas, rect: RectF, bytes: ByteArray): Boolean {
        val source = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        } ?: return false
        if (source.width <= 0 || source.height <= 0 || rect.width() <= 0f || rect.height() <= 0f) {
            source.recycle()
            return false
        }
        val factor = minOf(rect.width() / source.width, rect.height() / source.height)
        val drawnWidth = source.width * factor
        val drawnHeight = source.height * factor
        val dst = RectF(
            rect.left + (rect.width() - drawnWidth) / 2f,
            rect.top + (rect.height() - drawnHeight) / 2f,
            rect.left + (rect.width() + drawnWidth) / 2f,
            rect.top + (rect.height() + drawnHeight) / 2f,
        )
        canvas.drawBitmap(source, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        source.recycle()
        return true
    }

    private fun drawMissingBox(canvas: Canvas, rect: RectF, scale: Float) {
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * scale
            color = Color.argb(120, 176, 96, 0)
        }
        canvas.drawRect(rect, border)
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
