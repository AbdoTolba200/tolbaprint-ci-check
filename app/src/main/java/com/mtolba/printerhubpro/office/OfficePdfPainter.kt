package com.mtolba.printerhubpro.office

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.StyleSpan
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * Paints a page plan onto a PDF.
 *
 * It is deliberately thin: it walks the plan, draws each cell frame as a rectangle and each line
 * through one text layout, and decides nothing. Where a line sits, how wide a column is, whether a
 * header row came back on the next page, all of that was decided in the plan, where it can be tested
 * on a plain JVM. A painter that re-measured anything would be a second layout, and the two would
 * disagree the first time a font changed.
 *
 * One line, one layout. A line's spans become one spannable string with a style span and an absolute
 * size span per run, and that string goes through a single [StaticLayout]. This is the part that
 * cannot be done by drawing each span in turn: the platform's shaper and its bidirectional
 * reordering work across a whole paragraph, so drawing runs separately would place each run in its
 * own order and put a mixed Arabic and Latin line out in the wrong sequence. The spans keep their
 * own bold, italic and size while the line stays one line.
 *
 * Page sizes are points, which is what a PDF page is: a 595 by 842 page is A4, and the printer's own
 * scaling is the printer's business.
 */
object OfficePdfPainter {

    data class Result(val file: File, val pages: Int, val notes: List<String>)

    fun paintDocx(document: DocxDocument, out: File, typeface: Typeface): Result {
        val plan = DocxLayout.plan(document, AndroidTextMetrics(typeface))
        return paint(plan.pages, out, typeface, plan.notes.map { it.code })
    }

    fun paintXlsx(workbook: XlsxWorkbook, out: File, typeface: Typeface): Result {
        val plan = XlsxLayout.plan(workbook, AndroidTextMetrics(typeface))
        return paint(plan.pages, out, typeface, plan.notes.map { it.code })
    }

    /** Paints pages that were planned elsewhere, so a test can plan on the JVM and paint here. */
    fun paint(pages: List<PlannedPage>, out: File, typeface: Typeface, notes: List<String> = emptyList()): Result {
        val document = PdfDocument()
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BLACK
            this.typeface = typeface
        }
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.5f
            color = RULE_GREY
        }
        try {
            var number = 1
            for (page in pages) {
                val info = PdfDocument.PageInfo.Builder(
                    page.widthPt.toInt(),
                    page.heightPt.toInt(),
                    number
                ).create()
                val pdfPage = document.startPage(info)
                val canvas = pdfPage.canvas
                for (frame in page.frames) {
                    canvas.drawRect(
                        frame.xPt,
                        frame.yPt,
                        frame.xPt + frame.widthPt,
                        frame.yPt + frame.heightPt,
                        rule
                    )
                }
                for (line in page.lines) {
                    val spannable = spannableOf(line)
                    if (spannable.isEmpty()) continue
                    text.textSize = line.sizePt
                    val layout = StaticLayout.Builder
                        .obtain(spannable, 0, spannable.length, text, line.widthPt.roundToInt().coerceAtLeast(1))
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(false)
                        .build()
                    canvas.save()
                    // The plan states the top of the line box; the layout draws from its own top.
                    canvas.translate(line.xPt, line.yPt)
                    layout.draw(canvas)
                    canvas.restore()
                }
                document.finishPage(pdfPage)
                number++
            }
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { document.writeTo(it) }
            return Result(out, number - 1, notes)
        } finally {
            document.close()
        }
    }

    /**
     * One line as one spannable string: every span keeps its own bold, italic and size, and the
     * whole line stays a single string so the shaper and the bidi algorithm see it together.
     */
    private fun spannableOf(line: PlannedLine): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        for (span in line.spans) {
            if (span.text.isEmpty()) continue
            val start = builder.length
            builder.append(span.text)
            val end = builder.length
            if (span.bold && span.italic) {
                builder.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, end, SPAN_FLAGS)
            } else if (span.bold) {
                builder.setSpan(StyleSpan(Typeface.BOLD), start, end, SPAN_FLAGS)
            } else if (span.italic) {
                builder.setSpan(StyleSpan(Typeface.ITALIC), start, end, SPAN_FLAGS)
            }
            builder.setSpan(AbsoluteSizeSpan(span.sizePt.roundToInt()), start, end, SPAN_FLAGS)
        }
        return builder
    }

    private const val SPAN_FLAGS = SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE
    private const val BLACK = 0xFF000000.toInt()
    private const val RULE_GREY = 0xFF444444.toInt()
}
