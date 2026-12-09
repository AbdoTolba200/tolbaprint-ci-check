package com.mtolba.printerhubpro.printing

import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import com.mtolba.printerhubpro.network.ReaderLayout
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Row 52.23: lays extracted article text out as an A4 PDF using Android's own text layout, so
 * Arabic is shaped and right-aligned by the platform. Written, not compiled, not run.
 *
 * [Result.pages] is the page count of the PDF this produced. It is not a printed page count: the
 * printer or print service can still scale it.
 */
object ArticlePdfRenderer {
    data class Result(val file: File, val pages: Int)

    private const val PARAGRAPH_GAP = 8f

    /**
     * 52.19: the page is whatever [ArticlePageLayout] says it is - the person's [ReaderLayout] converted to
     * points - instead of four constants. The default is the A4 page those constants described, so a caller
     * that has no layout yet prints what it printed before.
     */
    /**
     * 52.19b: the same page, laid out from the request the bridge call produced. One call, so the layout the
     * person chose cannot be dropped between reading the call and starting the page.
     */
    fun render(request: ArticleRenderRequest, outputDir: File, pdfTypeface: Typeface): Result =
        render(request.title, request.paragraphs, outputDir, pdfTypeface, request.layout)

    fun render(
        title: String,
        paragraphs: List<String>,
        outputDir: File,
        pdfTypeface: Typeface,
        layout: ReaderLayout = ReaderLayout()
    ): Result {
        require(paragraphs.isNotEmpty()) { "No article text to render" }
        val geometry = ArticlePageLayout.forLayout(layout)
            ?: error("ReaderLayout $layout has no page to render")
        outputDir.mkdirs()
        // 52.19a fix: a PDF canvas is measured in points, and StaticLayout needs that width as a whole
        // number of them. Rounded once, so the layout box and the clip rect are the same box.
        val width = geometry.textBoxWidthPt.roundToInt()
        val bottom = geometry.heightPt - geometry.marginPt

        val titlePaint = TextPaint().apply {
            isAntiAlias = true
            textSize = geometry.titleTypePt
            this.typeface = Typeface.create(pdfTypeface, Typeface.BOLD)
            color = 0xFF000000.toInt()
        }
        val bodyPaint = TextPaint().apply {
            isAntiAlias = true
            textSize = geometry.bodyTypePt
            this.typeface = pdfTypeface
            color = 0xFF000000.toInt()
        }

        val doc = PdfDocument()
        try {
            var pageNo = 1
            var page = doc.startPage(
                PdfDocument.PageInfo.Builder(geometry.widthPt, geometry.heightPt, pageNo).create()
            )
            var canvas: Canvas = page.canvas
            var y = geometry.marginPt

            fun layoutFor(text: String, paint: TextPaint): StaticLayout =
                StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, 1.25f)
                    .build()

            fun drawBlock(text: String, paint: TextPaint) {
                if (text.isBlank()) return
                val layout = layoutFor(text, paint)
                for (i in 0 until layout.lineCount) {
                    val top = layout.getLineTop(i)
                    val lineBottom = layout.getLineBottom(i)
                    val h = (lineBottom - top).toFloat()
                    if (y + h > bottom) {
                        doc.finishPage(page)
                        pageNo++
                        page = doc.startPage(
                            PdfDocument.PageInfo.Builder(geometry.widthPt, geometry.heightPt, pageNo).create()
                        )
                        canvas = page.canvas
                        y = geometry.marginPt
                    }
                    canvas.save()
                    canvas.translate(geometry.marginPt, y - top)
                    canvas.clipRect(0f, top.toFloat(), width.toFloat(), lineBottom.toFloat())
                    layout.draw(canvas)
                    canvas.restore()
                    y += h
                }
                y += PARAGRAPH_GAP
            }

            drawBlock(title, titlePaint)
            for (p in paragraphs) drawBlock(p, bodyPaint)
            doc.finishPage(page)

            val out = File(outputDir, "article_${UUID.randomUUID()}.pdf")
            FileOutputStream(out).use { doc.writeTo(it) }
            if (!out.isFile || out.length() <= 0L) {
                out.delete()
                error("PDF write produced an empty file")
            }
            return Result(out, pageNo)
        } finally {
            doc.close()
        }
    }
}
