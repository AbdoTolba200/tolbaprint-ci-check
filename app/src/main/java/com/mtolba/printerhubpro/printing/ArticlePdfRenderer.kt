package com.mtolba.printerhubpro.printing

import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Row 52.23: lays extracted article text out as an A4 PDF using Android's own text layout, so
 * Arabic is shaped and right-aligned by the platform. Written, not compiled, not run.
 *
 * [Result.pages] is the page count of the PDF this produced. It is not a printed page count: the
 * printer or print service can still scale it.
 */
object ArticlePdfRenderer {
    data class Result(val file: File, val pages: Int)

    private const val PAGE_W = 595 // A4 in points
    private const val PAGE_H = 842
    private const val MARGIN = 48
    private const val PARAGRAPH_GAP = 8f

    fun render(title: String, paragraphs: List<String>, outputDir: File, pdfTypeface: Typeface): Result {
        require(paragraphs.isNotEmpty()) { "No article text to render" }
        outputDir.mkdirs()
        val width = PAGE_W - 2 * MARGIN
        val bottom = (PAGE_H - MARGIN).toFloat()

        val titlePaint = TextPaint().apply {
            isAntiAlias = true
            textSize = 20f
            this.typeface = Typeface.create(pdfTypeface, Typeface.BOLD)
            color = 0xFF000000.toInt()
        }
        val bodyPaint = TextPaint().apply {
            isAntiAlias = true
            textSize = 12f
            this.typeface = pdfTypeface
            color = 0xFF000000.toInt()
        }

        val doc = PdfDocument()
        try {
            var pageNo = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
            var canvas: Canvas = page.canvas
            var y = MARGIN.toFloat()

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
                        page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
                        canvas = page.canvas
                        y = MARGIN.toFloat()
                    }
                    canvas.save()
                    canvas.translate(MARGIN.toFloat(), y - top)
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
