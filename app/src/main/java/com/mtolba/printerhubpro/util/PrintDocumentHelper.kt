package com.mtolba.printerhubpro.util

import android.content.Context
import android.util.Log
import com.mtolba.printerhubpro.printing.DocumentSendPolicy
import com.mtolba.printerhubpro.printing.PageRangeRefusal
import com.mtolba.printerhubpro.printing.PrintRefused
import com.mtolba.printerhubpro.printing.RenderedDocumentCheck
import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.util.Locale
import kotlin.math.max

object PrintDocumentHelper {
    private const val TAG = "PrintDocumentHelper"

    data class FileMeta(
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long
    )

    data class PreparedPrintFile(
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val sourceUri: Uri? = null,
        val tempFile: File? = null,
        val pageCount: Int? = null
    )

    data class PageRangeParseResult(
        val pages: Set<Int>,
        val error: String? = null,
        /**
         * The refusal as a key the screens can word, and the facts its sentence needs. Blank for the
         * refusals that still speak only [error]: those reach a person as a sentence written here, which is
         * the shape this row is moving away from one refusal at a time.
         */
        val code: String = "",
        val params: Map<String, String> = emptyMap()
    )

    fun readFileMeta(context: Context, uri: Uri): FileMeta {
        val resolver = context.contentResolver
        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "مستند"
        var sizeBytes = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) displayName = cursor.getString(nameIndex) ?: displayName
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) sizeBytes = cursor.getLong(sizeIndex)
            }
        }
        val mimeType = resolver.getType(uri).orEmpty().ifBlank { guessMimeType(displayName) }
        return FileMeta(displayName = displayName, mimeType = mimeType, sizeBytes = sizeBytes)
    }

    fun getPdfPageCount(context: Context, uri: Uri): Int? {
        val descriptor = openPdfDescriptor(context, uri) ?: return null
        // A renderer that cannot read the file is a different failure from a descriptor that never
        // opened, and the two look identical on screen. Both now say which one happened.
        return try {
            descriptor.use { pfd -> PdfRenderer(pfd).use { renderer -> renderer.pageCount } }
        } catch (e: Exception) {
            Log.e(
                TAG,
                "opened $uri but PdfRenderer could not read it: ${e.javaClass.simpleName}: ${e.message}",
                e
            )
            null
        }
    }

    fun renderPdfThumbnail(context: Context, uri: Uri, pageNumber: Int, maxWidthPx: Int = 320): Bitmap? {
        val descriptor = openPdfDescriptor(context, uri) ?: return null
        descriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val pageIndex = pageNumber - 1
                if (pageIndex !in 0 until renderer.pageCount) return null
                renderer.openPage(pageIndex).use { page ->
                    val baseWidth = max(page.width, 1)
                    val baseHeight = max(page.height, 1)
                    val scale = maxWidthPx.toFloat() / baseWidth.toFloat()
                    val width = max((baseWidth * scale).toInt(), 1)
                    val height = max((baseHeight * scale).toInt(), 1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bitmap
                }
            }
        }
    }

    fun createFilteredPdfFile(context: Context, sourceUri: Uri, selectedPages: Set<Int>): PreparedPrintFile? {
        if (selectedPages.isEmpty()) return null
        val descriptor = openPdfDescriptor(context, sourceUri) ?: return null
        val orderedPages = selectedPages.toList().sorted()
        descriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val safePages = orderedPages.filter { it in 1..renderer.pageCount }
                if (safePages.isEmpty()) return null
                val meta = readFileMeta(context, sourceUri)
                if (safePages.size == renderer.pageCount && safePages.first() == 1 && safePages.last() == renderer.pageCount) {
                    return PreparedPrintFile(
                        displayName = meta.displayName,
                        mimeType = meta.mimeType,
                        sizeBytes = meta.sizeBytes,
                        sourceUri = sourceUri,
                        pageCount = renderer.pageCount
                    )
                }
                val output = File(context.cacheDir, "tolbaprint_selected_${System.currentTimeMillis()}.pdf")
                val document = PdfDocument()
                try {
                    safePages.forEachIndexed { outputIndex, pageNumber ->
                        renderer.openPage(pageNumber - 1).use { page ->
                            val width = max(page.width, 1)
                            val height = max(page.height, 1)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            try {
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val pageInfo = PdfDocument.PageInfo.Builder(width, height, outputIndex + 1).create()
                                val docPage = document.startPage(pageInfo)
                                docPage.canvas.drawBitmap(bitmap, 0f, 0f, null)
                                document.finishPage(docPage)
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    output.outputStream().use { document.writeTo(it) }
                } finally {
                    document.close()
                }
                // The same question the file variant asks, on the road the confirm screen takes: this filter
                // was told to copy safePages.size pages, and the file it just wrote is read back before anyone
                // is offered it. One check, two call sites - a uri and a file are the same render, and a check
                // on the road a job takes is not a check on the road a person takes.
                val renderedCheck = RenderedDocumentCheck.of(output, safePages.size)
                when (val renderedDecision = DocumentSendPolicy.decide(renderedCheck)) {
                    is DocumentSendPolicy.Decision.Refuse -> throw PrintRefused(
                        renderedDecision.code,
                        DocumentSendPolicy.sentence(renderedCheck)
                    )
                    is DocumentSendPolicy.Decision.Warn -> Log.w(
                        TAG,
                        "rendered document check ${renderedDecision.code}: " +
                            DocumentSendPolicy.describe(renderedCheck)
                    )
                    is DocumentSendPolicy.Decision.Proceed -> Unit
                }
                return PreparedPrintFile(
                    displayName = meta.displayName.substringBeforeLast('.', meta.displayName) + "_محدد.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = output.length(),
                    tempFile = output,
                    pageCount = safePages.size
                )
            }
        }
    }

    fun createFilteredPdfFileFromFile(
        context: Context,
        sourceFile: File,
        selectedPages: Set<Int>,
        displayName: String = sourceFile.name
    ): PreparedPrintFile? {
        if (selectedPages.isEmpty() || !sourceFile.exists() || !sourceFile.isFile) return null
        val descriptor = runCatching {
            ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull() ?: return null
        val orderedPages = selectedPages.toList().sorted()
        descriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val safePages = orderedPages.filter { it in 1..renderer.pageCount }
                if (safePages.isEmpty()) return null
                if (safePages.size == renderer.pageCount && safePages.first() == 1 && safePages.last() == renderer.pageCount) {
                    return PreparedPrintFile(
                        displayName = displayName,
                        mimeType = "application/pdf",
                        sizeBytes = sourceFile.length(),
                        tempFile = sourceFile,
                        pageCount = renderer.pageCount
                    )
                }
                val output = File(context.cacheDir, "tolbaprint_selected_${System.currentTimeMillis()}.pdf")
                val document = PdfDocument()
                try {
                    safePages.forEachIndexed { outputIndex, pageNumber ->
                        renderer.openPage(pageNumber - 1).use { page ->
                            val width = max(page.width, 1)
                            val height = max(page.height, 1)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            try {
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val pageInfo = PdfDocument.PageInfo.Builder(width, height, outputIndex + 1).create()
                                val docPage = document.startPage(pageInfo)
                                docPage.canvas.drawBitmap(bitmap, 0f, 0f, null)
                                document.finishPage(docPage)
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    output.outputStream().use { document.writeTo(it) }
                } finally {
                    document.close()
                }
                // The render is finished; the question is whether it wrote what it was told to write. The claim
                // is the number of pages this filter copied, and the answer is read back out of the bytes that
                // were just written. A person who asks for five pages and gets four has spent paper and lost a
                // page, so a short render refuses here, before the file is ever offered to a printer.
                val renderedCheck = RenderedDocumentCheck.of(output, safePages.size)
                when (val renderedDecision = DocumentSendPolicy.decide(renderedCheck)) {
                    is DocumentSendPolicy.Decision.Refuse -> throw PrintRefused(
                        renderedDecision.code,
                        DocumentSendPolicy.sentence(renderedCheck)
                    )
                    is DocumentSendPolicy.Decision.Warn -> Log.w(
                        TAG,
                        "rendered document check ${renderedDecision.code}: " +
                            DocumentSendPolicy.describe(renderedCheck)
                    )
                    is DocumentSendPolicy.Decision.Proceed -> Unit
                }
                return PreparedPrintFile(
                    displayName = displayName.substringBeforeLast('.', displayName) + "_محدد.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = output.length(),
                    tempFile = output,
                    pageCount = safePages.size
                )
            }
        }
    }

    fun buildPreparedFiles(context: Context, uris: List<Uri>): List<PreparedPrintFile> {
        return uris.map { uri ->
            val meta = readFileMeta(context, uri)
            PreparedPrintFile(
                displayName = meta.displayName,
                mimeType = meta.mimeType,
                sizeBytes = meta.sizeBytes,
                sourceUri = uri,
                pageCount = if (isPdf(meta)) getPdfPageCount(context, uri) else null
            )
        }
    }

    fun parsePageRange(rangeText: String, pageCount: Int): PageRangeParseResult {
        // The page count is not known, so no range can be checked against it. This one has no sentence of its
        // own: nothing was typed wrongly, and the door that shows a sentence has nothing true to show here.
        if (pageCount <= 0) {
            return PageRangeParseResult(emptySet(), code = PageRangeRefusal.DOCUMENT_PAGES_UNKNOWN)
        }
        val cleaned = rangeText.trim()
        if (cleaned.isBlank() || cleaned.equals("all", true) || cleaned.equals("الكل", true) || cleaned == "*") {
            return PageRangeParseResult((1..pageCount).toSet())
        }

        val pages = sortedSetOf<Int>()
        cleaned.split(',').map { it.trim() }.filter { it.isNotBlank() }.forEach { part ->
            if ('-' in part) {
                val tokens = part.split('-', limit = 2).map { it.trim() }
                val start = tokens.getOrNull(0)?.toIntOrNull()
                val end = tokens.getOrNull(1)?.toIntOrNull()
                if (start == null || end == null) {
                    return PageRangeParseResult(
                        emptySet(),
                        "تنسيق نطاق الصفحات غير صحيح",
                        PageRangeRefusal.FORMAT_INVALID
                    )
                }
                if (start < 1 || end < 1 || start > end || end > pageCount) {
                    return PageRangeParseResult(
                        emptySet(),
                        "نطاق الصفحات خارج الصفحات المتاحة",
                        PageRangeRefusal.OUT_OF_DOCUMENT,
                        PageRangeRefusal.paramsFor(pageCount, start, end)
                    )
                }
                (start..end).forEach { pages += it }
            } else {
                val page = part.toIntOrNull() ?: return PageRangeParseResult(
                    emptySet(),
                    "رقم الصفحة غير صحيح",
                    PageRangeRefusal.PAGE_NOT_A_NUMBER,
                    PageRangeRefusal.paramsForPart(part)
                )
                if (page !in 1..pageCount) {
                    return PageRangeParseResult(
                        emptySet(),
                        "نطاق الصفحات خارج الصفحات المتاحة",
                        PageRangeRefusal.OUT_OF_DOCUMENT,
                        PageRangeRefusal.paramsFor(pageCount, page, page)
                    )
                }
                pages += page
            }
        }

        if (pages.isEmpty()) {
            return PageRangeParseResult(
                emptySet(),
                "لم يتم اختيار أي صفحات",
                PageRangeRefusal.NAMES_NO_PAGE,
                mapOf("pages" to pageCount.toString())
            )
        }
        return PageRangeParseResult(pages)
    }

    fun compressPagesToRange(pages: Set<Int>, pageCount: Int): String {
        if (pageCount > 0 && pages.size == pageCount && (1..pageCount).all { it in pages }) return "All"
        val sorted = pages.toList().sorted()
        if (sorted.isEmpty()) return ""
        val chunks = mutableListOf<String>()
        var start = sorted.first()
        var previous = start
        for (index in 1 until sorted.size) {
            val current = sorted[index]
            if (current == previous + 1) {
                previous = current
                continue
            }
            chunks += if (start == previous) "$start" else "$start-$previous"
            start = current
            previous = current
        }
        chunks += if (start == previous) "$start" else "$start-$previous"
        return chunks.joinToString(",")
    }

    fun formatFileSize(sizeBytes: Long): String {
        if (sizeBytes < 0) return "--"
        if (sizeBytes < 1024) return "$sizeBytes بايت"
        val kb = sizeBytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f كيلوبايت", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f ميجابايت", mb)
        return String.format(Locale.US, "%.2f جيجابايت", mb / 1024.0)
    }

    fun isPdf(meta: FileMeta): Boolean = meta.mimeType.contains("pdf", true) || meta.displayName.lowercase(Locale.US).endsWith(".pdf")
    fun isImage(meta: FileMeta): Boolean = meta.mimeType.startsWith("image/") || meta.displayName.lowercase(Locale.US).matches(Regex(".*\\.(png|jpg|jpeg|webp)$"))

    private fun openPdfDescriptor(context: Context, uri: Uri): ParcelFileDescriptor? {
        // This used to swallow the reason entirely, and printer-sim 56 paid for it: the preview said
        // "Couldn't prepare the preview" and nothing anywhere said why the file could not be opened.
        // The message is now in the log, and the caller still gets null exactly as before.
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: Exception) {
            Log.e(
                TAG,
                "could not open $uri for reading as a PDF: ${e.javaClass.simpleName}: ${e.message}",
                e
            )
            null
        }
    }

    private fun guessMimeType(name: String): String {
        val lower = name.lowercase(Locale.US)
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".txt") -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
