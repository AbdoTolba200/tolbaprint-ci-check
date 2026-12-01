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

    fun assemble(jpegPages: List<File>, dpi: Int, output: File): Boolean {
        if (jpegPages.isEmpty()) return false
        val pdf = PdfDocument()
        return try {
            var written = 0
            jpegPages.forEachIndexed { index, file ->
                val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return@forEachIndexed
                try {
                    val info = PdfDocument.PageInfo.Builder(
                        pointsFor(bitmap.width, dpi), pointsFor(bitmap.height, dpi), index + 1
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
        } catch (_: Throwable) {
            false
        } finally {
            pdf.close()
        }
    }
}
