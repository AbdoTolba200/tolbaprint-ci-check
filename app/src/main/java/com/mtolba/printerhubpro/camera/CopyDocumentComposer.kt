package com.mtolba.printerhubpro.camera

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream

/**
 * Row 52.26: several camera pages become one printable document, in the order the user arranged them.
 *
 * The app's send path takes a file, so the pages are composed into a PDF here and handed to the same
 * `submitPrint` every other print uses. The page box is the paper the user chose, so that choice really
 * reaches the paper; each photo is fitted inside it with its aspect ratio kept, never stretched.
 */
object CopyDocumentComposer {

    /** Points, the unit a PDF page box is measured in. */
    private data class PageBox(val widthPt: Int, val heightPt: Int)

    private fun boxFor(paperSize: String?): PageBox = when (paperSize?.trim()?.uppercase()) {
        "A3" -> PageBox(842, 1191)
        "A5" -> PageBox(420, 595)
        "A6" -> PageBox(298, 420)
        "LETTER" -> PageBox(612, 792)
        "LEGAL" -> PageBox(612, 1008)
        "B5" -> PageBox(499, 709)
        // A4 is the app's own default page box, and the answer says which box was used, so this is never silent.
        else -> PageBox(595, 842)
    }

    /** The paper size the document was composed at, so the caller can say what was used. */
    fun paperSizeUsed(paperSize: String?): String {
        val name = paperSize?.trim()?.uppercase().orEmpty()
        return if (name in setOf("A3", "A4", "A5", "A6", "LETTER", "LEGAL", "B5")) name else "A4"
    }

    /**
     * True when every page was read and written. A page whose photo cannot be decoded fails the whole job
     * rather than printing a blank sheet in its place.
     */
    fun compose(pages: List<ScanPage>, paperSize: String?, outFile: File): Boolean {
        if (pages.isEmpty()) return false
        val box = boxFor(paperSize)
        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, page ->
                val bitmap = BitmapFactory.decodeFile(page.path) ?: return false
                val info = PdfDocument.PageInfo.Builder(box.widthPt, box.heightPt, index + 1).create()
                val pdfPage = document.startPage(info)
                val canvas = pdfPage.canvas
                canvas.drawColor(Color.WHITE)
                val scale = minOf(
                    box.widthPt.toFloat() / bitmap.width.toFloat(),
                    box.heightPt.toFloat() / bitmap.height.toFloat()
                )
                val drawnWidth = bitmap.width * scale
                val drawnHeight = bitmap.height * scale
                val left = (box.widthPt - drawnWidth) / 2f
                val top = (box.heightPt - drawnHeight) / 2f
                canvas.drawBitmap(
                    bitmap,
                    null,
                    RectF(left, top, left + drawnWidth, top + drawnHeight),
                    Paint(Paint.FILTER_BITMAP_FLAG)
                )
                document.finishPage(pdfPage)
                bitmap.recycle()
            }
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { document.writeTo(it) }
            return true
        } catch (error: Exception) {
            android.util.Log.w("CopyDocumentComposer", "composing ${pages.size} pages failed", error)
            return false
        } finally {
            document.close()
        }
    }
}
