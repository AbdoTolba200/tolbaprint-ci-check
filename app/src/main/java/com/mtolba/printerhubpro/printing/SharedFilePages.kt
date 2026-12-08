package com.mtolba.printerhubpro.printing

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor

/**
 * 50.34: the page count for a file that has just arrived from the share sheet.
 *
 * printer-sim run 42 caught the confirm card saying "Page count not known yet" for a PDF the app had
 * just been handed. The count was only read after the file was opened, so the one number a person
 * wants before deciding to print was missing at the moment the decision is made. This reads it at
 * intake, on the same pass that already reads the name and the size.
 *
 * Three answers, because they are three different facts:
 *  - [STATUS_COUNTED] with the number, when the format can be counted without laying it out (a PDF
 *    through PdfRenderer, an image as its single page);
 *  - [STATUS_UNREADABLE] with a reason, when the file IS one of those formats and the platform could
 *    not read it. That is a reason to stop, not a state to wait out, and the card must not say
 *    "not known yet" about it;
 *  - [STATUS_DEFERRED] when the count depends on layout at print time (text, Office documents), so
 *    nothing is invented here and the card says when the number arrives.
 *
 * Nothing here opens a print session or renders a page: pageCount on a PdfRenderer is a header read.
 */
object SharedFilePages {
    const val STATUS_COUNTED = "COUNTED"
    const val STATUS_UNREADABLE = "UNREADABLE"
    const val STATUS_DEFERRED = "DEFERRED"

    /** [count] is non-null only when [status] is COUNTED. [note] is for the log, never for the UI. */
    data class PageCount(val status: String, val count: Int? = null, val note: String = "") {
        companion object {
            fun counted(pages: Int): PageCount =
                if (pages > 0) PageCount(SharedFilePages.STATUS_COUNTED, pages) else unreadable("the document has no pages")

            fun unreadable(reason: String): PageCount = PageCount(SharedFilePages.STATUS_UNREADABLE, null, reason)

            fun deferred(reason: String): PageCount = PageCount(SharedFilePages.STATUS_DEFERRED, null, reason)
        }
    }

    private val IMAGE_SUFFIXES =
        listOf(".png", ".jpg", ".jpeg", ".webp", ".heic", ".heif", ".bmp", ".gif", ".tif", ".tiff")

    /** Which read a file needs, decided from the same name-and-mime evidence the intake uses. */
    enum class Route { PDF, IMAGE, LAYOUT }

    fun route(fileName: String, mimeType: String): Route {
        val name = fileName.lowercase()
        val mime = mimeType.lowercase()
        return when {
            mime == "application/pdf" || name.endsWith(".pdf") -> Route.PDF
            mime.startsWith("image/") || IMAGE_SUFFIXES.any { name.endsWith(it) } -> Route.IMAGE
            else -> Route.LAYOUT
        }
    }

    /**
     * Decides which of the three answers applies, by the same name-and-mime evidence the rest of the
     * intake uses. Routing is pure, so it is tested without a device; only the PDF read touches the
     * platform.
     */
    fun read(context: Context, uri: Uri, fileName: String, mimeType: String): PageCount =
        when (route(fileName, mimeType)) {
            Route.PDF -> readPdf(context, uri)
            Route.IMAGE -> PageCount.counted(1)
            Route.LAYOUT -> PageCount.deferred(
                "this format's page count is decided when the document is laid out for printing"
            )
        }

    private fun readPdf(context: Context, uri: Uri): PageCount {
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return PageCount.unreadable("the file could not be opened")
            renderer = PdfRenderer(descriptor)
            PageCount.counted(renderer.pageCount)
        } catch (error: Throwable) {
            // A password-protected or malformed PDF lands here. The class name is enough for the
            // log and the card says the count could not be read, which is the fact that matters.
            PageCount.unreadable(error.javaClass.simpleName + (error.message?.let { ": $it" } ?: ""))
        } finally {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
        }
    }
}
