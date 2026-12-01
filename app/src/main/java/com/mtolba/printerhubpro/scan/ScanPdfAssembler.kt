package com.mtolba.printerhubpro.scan

import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import java.io.File

/**
 * Phase 16: builds one multi-page PDF from the JPEG pages an ADF scan returns.
 * Needs a device/emulator to verify (uses android.graphics.pdf).
 */
object ScanPdfAssembler {
    /** Page size in PDF points (1/72 in) for a bitmap of [px] pixels scanned at [dpi]. */
    fun pointsFor(px: Int, dpi: Int): Int = ((px * 72.0) / dpi.coerceAtLeast(1)).toInt().coerceAtLeast(1)

    /**
     * Builds the PDF. [pageWidthPx] and [pageHeightPx] are the page bounds BEFORE any sampling down
     * (the plan's region at the planned dpi); sizing from the decoded bitmap would make a page that
     * was sampled at 2 come out half A4. Pass 0 for either to fall back to the bitmap, which is only
     * right when nothing was sampled.
     */
    fun assemble(
        jpegPages: List<File>,
        dpi: Int,
        pageWidthPx: Int,
        pageHeightPx: Int,
        output: File
    ): Boolean {
        if (jpegPages.isEmpty()) return false
        val pdf = PdfDocument()
        return try {
            var written = 0
            jpegPages.forEachIndexed { index, file ->
                // 16a9: read the declared size first and refuse anything too large to decode, then
                // sample down to the target. A 40 MP page decoded at full size is a 160 MB bitmap on a
                // phone, and the file's own header is what says how big it is.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (!ScanBounds.decodeAllowed(bounds.outWidth, bounds.outHeight)) return false
                val options = BitmapFactory.Options().apply {
                    inSampleSize = ScanBounds.inSampleSizeFor(bounds.outWidth, bounds.outHeight)
                }
                val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: return@forEachIndexed
                try {
                    val widthPx = if (pageWidthPx > 0) pageWidthPx else bitmap.width
                    val heightPx = if (pageHeightPx > 0) pageHeightPx else bitmap.height
                    val info = PdfDocument.PageInfo.Builder(
                        pointsFor(widthPx, dpi), pointsFor(heightPx, dpi), index + 1
                    ).create()
                    val page = pdf.startPage(info)
                    val dest = android.graphics.Rect(0, 0, info.pageWidth, info.pageHeight)
                    page.canvas.drawBitmap(bitmap, null, dest, null)
                    pdf.finishPage(page)
                    written++
                } finally {
                    bitmap.recycle()
                }
            }
            if (written != jpegPages.size) return false
            output.outputStream().use { pdf.writeTo(it) }
            output.length() > 0
        } catch (t: Throwable) {
            // 16a9: an interrupt is not a failed assembly. Rethrow it so a cancelled scan is not
            // reported as a PDF error.
            if (t is InterruptedException || t is java.util.concurrent.CancellationException) throw t
            false
        } finally {
            pdf.close()
        }
    }
}
