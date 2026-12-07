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
        // Every size PaperSize can name has a box here, or a preset in that size would be composed at
        // the A4 default while paperSizeUsed reported the size the user chose.
        "JIS_B5" -> PageBox(516, 728)
        "LEDGER", "TABLOID" -> PageBox(792, 1224)
        // A4 is the app's own default page box, and the answer says which box was used, so this is never silent.
        else -> PageBox(595, 842)
    }

    /**
     * 52.25: one captured page, corrected. The geometry decision is PageCleanup's (ordered corners and
     * the flattened size); the pixel work is here because a bitmap is what this side has. The white
     * level is computed once from the page's own grey levels and applied to every channel, so a page
     * is whitened by the same decision its grey preview would get.
     */
    private fun correctedPage(source: android.graphics.Bitmap): android.graphics.Bitmap {
        val plan = PageCleanup.correction(source.width, source.height, null)
        val count = source.width * source.height
        val pixels = IntArray(count)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        val grey = IntArray(count) { index ->
            val pixel = pixels[index]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            (r * 299 + g * 587 + b * 114) / 1000
        }
        val white = PageCleanup.whiteLevel(grey)
        if (white in 1..254) {
            for (index in 0 until count) {
                val pixel = pixels[index]
                val r = (((pixel shr 16) and 0xFF) * 255 / white).coerceIn(0, 255)
                val g = (((pixel shr 8) and 0xFF) * 255 / white).coerceIn(0, 255)
                val b = ((pixel and 0xFF) * 255 / white).coerceIn(0, 255)
                pixels[index] = (pixel and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }
        return android.graphics.Bitmap.createBitmap(pixels, plan.width, plan.height, android.graphics.Bitmap.Config.ARGB_8888)
    }

    /** The paper size the document was composed at, so the caller can say what was used. */
    fun paperSizeUsed(paperSize: String?): String {
        val name = paperSize?.trim()?.uppercase().orEmpty()
        return if (name in setOf("A3", "A4", "A5", "A6", "LETTER", "LEGAL", "B5", "JIS_B5", "LEDGER", "TABLOID")) {
            name
        } else {
            "A4"
        }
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
                val decoded = BitmapFactory.decodeFile(page.path) ?: return false
                // 52.25: the fallback's correction step. The app's own camera copy is what runs when the
                // platform document scanner is not available, and every page it captures is corrected
                // here before it reaches the PDF: corners ordered, output size from the longer opposite
                // edges, and the paper level stretched to white. No live-frame edge detection yet, so
                // the corners are the frame's own and the page is corrected as framed, never cropped to
                // a guess (Row52_25AutoCropPerspectiveLightingTest.edgesDetectedOnRealFrame is @Ignore
                // and listed on ROW_PDF_ARABIC_DEVICE_STAGE.md).
                val bitmap = correctedPage(decoded)
                if (bitmap !== decoded) decoded.recycle()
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
