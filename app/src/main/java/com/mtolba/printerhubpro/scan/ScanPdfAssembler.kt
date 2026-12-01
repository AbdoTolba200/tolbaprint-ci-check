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
     * Builds the PDF and returns null, or the reason it could not.
     *
     * [pageWidthPx] and [pageHeightPx] are the page bounds BEFORE any sampling down (the plan's region
     * at the planned dpi), and they are required: sizing from the decoded bitmap would make a page
     * that was sampled at 2 come out half A4. The bitmap is only ever drawn into that box.
     */
    fun assemble(
        jpegPages: List<File>,
        dpi: Int,
        pageWidthPx: Int,
        pageHeightPx: Int,
        output: File
    ): String? {
        // 16a10: the caller always passes the planned page size. A page with no planned size has no
        // honest page size at all, so it is refused rather than sized from a bitmap that may be sampled.
        if (jpegPages.isEmpty()) return "PDF_ASSEMBLY_FAILED"
        if (pageWidthPx <= 0 || pageHeightPx <= 0) return "PDF_ASSEMBLY_FAILED"
        val pdf = PdfDocument()
        return try {
            var written = 0
            jpegPages.forEachIndexed { index, file ->
                // 16a9: read the declared size first and refuse anything too large to decode, then
                // sample down to the target. A 40 MP page decoded at full size is a 160 MB bitmap on a
                // phone, and the file's own header is what says how big it is.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                // 16a11: an unreadable header is a PDF failure; only a positive size over the decode
                // cap is SCAN_TOO_LARGE.
                ScanBounds.decodeVerdict(bounds.outWidth, bounds.outHeight)?.let { return it }
                val options = BitmapFactory.Options().apply {
                    inSampleSize = ScanBounds.inSampleSizeFor(bounds.outWidth, bounds.outHeight)
                }
                val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: return@forEachIndexed
                try {
                    val widthPx = pageWidthPx
                    val heightPx = pageHeightPx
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
            if (written != jpegPages.size) return "PDF_ASSEMBLY_FAILED"
            output.outputStream().use { pdf.writeTo(it) }
            if (output.length() <= 0L) "PDF_ASSEMBLY_FAILED" else null
        } catch (t: Throwable) {
            // 16a9: an interrupt is not a failed assembly. Rethrow it so a cancelled scan is not
            // reported as a PDF error.
            if (t is InterruptedException || t is java.util.concurrent.CancellationException) throw t
            "PDF_ASSEMBLY_FAILED"
        } finally {
            pdf.close()
        }
    }
}
