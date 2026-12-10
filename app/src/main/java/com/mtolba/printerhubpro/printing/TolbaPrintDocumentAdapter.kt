package com.mtolba.printerhubpro.printing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import kotlin.math.max
import kotlin.math.min

/** 50.85: the tag the one log line below writes under. */
private const val TAG = "TolbaPrintDocumentAdapter"

class TolbaPrintDocumentAdapter(
    private val file: File,
    private val displayName: String = file.name,
    /**
     * Spec 8.11 / 8.20: clockwise rotation of every page, a multiple of 90 (PrintPayload.rotationDegrees).
     * A value that is not a multiple of 90 fails the write with a reason; it never prints unrotated.
     */
    private val rotationDegrees: Int = 0,
    /** Per-page quarter turns by 1-based SOURCE page number. A page here overrides [rotationDegrees]. */
    pageRotations: Map<Int, Int> = emptyMap()
) : PrintDocumentAdapter() {
    private val cleanedRotations: Map<Int, Int> = PageRotation.normalizeAll(pageRotations)

    /** Quarter turns for a source page: its own entry if it has one, otherwise the document-wide turn. */
    private fun turnsFor(sourcePage: Int): Int {
        // 50.85: a key, not a sentence. A sentence written here could only ever speak Arabic, and the
        // screen that shows this refusal words the key in the language on screen. The value goes to the
        // log line beside it, so the number is not lost from the diagnosis.
        check(rotationDegrees % 90 == 0) {
            Log.w(TAG, "rotationDegrees=$rotationDegrees is not a quarter turn")
            "ROTATION_NOT_A_QUARTER_TURN"
        }
        return cleanedRotations[sourcePage] ?: PageRotation.normalize(rotationDegrees / 90)
    }

    /** Starts a page whose size is the turned size and whose canvas is set so the upright drawing lands turned. */
    private fun PdfDocument.startTurnedPage(width: Int, height: Int, number: Int, turns: Int): PdfDocument.Page {
        val (turnedWidth, turnedHeight) = PageRotation.rotatedSize(width, height, turns)
        val page = startPage(PdfDocument.PageInfo.Builder(turnedWidth, turnedHeight, number).create())
        if (PageRotation.normalize(turns) != PageRotation.NONE) {
            val (tx, ty, degrees) = PageRotation.canvasTransform(width, height, turns)
            page.canvas.translate(tx, ty)
            page.canvas.rotate(degrees)
        }
        return page
    }

    private var latestAttributes: PrintAttributes? = null
    private var sourcePageCount: Int = PrintDocumentInfo.PAGE_COUNT_UNKNOWN

    /** Spec §8.1: what this file is, decided from its own first bytes, so no format is turned away. */
    private val sourcePlan: DocumentTypeRouter.Plan by lazy {
        DocumentTypeRouter.plan(file.name, "", readSignature(64))
    }

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes?,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback?,
        extras: Bundle?
    ) {
        latestAttributes = newAttributes
        if (cancellationSignal?.isCanceled == true) {
            callback?.onLayoutCancelled()
            return
        }
        sourcePageCount = when {
            isPdfSource() -> detectPdfPageCount() ?: PrintDocumentInfo.PAGE_COUNT_UNKNOWN
            isImageSource() -> 1
            // Spec §8.2: a text file is not one page. Reporting 1 while the write produces N made the
            // system print dialog show a page count and page ranges that were not what came out.
            isTextSource() -> textPageCount()
            else -> extractedPageCount()
        }
        val info = PrintDocumentInfo.Builder(displayName)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(sourcePageCount)
            .build()
        callback?.onLayoutFinished(info, oldAttributes != newAttributes)
    }

    override fun onWrite(
        pages: Array<PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal,
        callback: WriteResultCallback
    ) {
        if (cancellationSignal.isCanceled) {
            callback.onWriteCancelled()
            return
        }
        runCatching {
            when {
                isPdfSource() -> writePdfSource(pages, destination, cancellationSignal)
                isImageSource() -> writeImageSource(pages, destination, cancellationSignal)
                isTextSource() -> writeTextSource(pages, destination, cancellationSignal)
                // Spec §8.30/§8.37: office documents, archives and unknown bytes print their text
                // instead of failing the job. No format is turned away.
                else -> writeExtractedSource(pages, destination, cancellationSignal)
            }
        }.onSuccess {
            callback.onWriteFinished(it)
        }.onFailure {
            if (cancellationSignal.isCanceled) {
                callback.onWriteCancelled()
            } else {
                callback.onWriteFailed(it.message ?: "Write failed")
            }
        }
    }

    private fun writePdfSource(
        requestedRanges: Array<PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal
    ): Array<PageRange> {
        val pageCount = detectPdfPageCount() ?: error("Cannot open PDF source")
        val selectedPages = expandRequestedPages(requestedRanges, pageCount)
        if (selectedPages.isEmpty()) {
            destination.fileDescriptor.syncSafe()
            return emptyArray()
        }
        val anyTurn = selectedPages.any { turnsFor(it) != PageRotation.NONE }
        val allPages = selectedPages.size == pageCount && selectedPages.firstOrNull() == 1 && selectedPages.lastOrNull() == pageCount
        if (anyTurn && allPages && cleanedRotations.isEmpty() && file.length() <= MAX_EXTRACTION_BYTES) {
            // Same turn on every page: set /Rotate in the file itself, so the text layer survives. A document
            // the rotator refuses (encrypted, indirect or inherited /Rotate) falls through to the drawing path
            // below, which still turns every page. It is never printed unrotated.
            val outcome = PdfPageRotator.rotate(file.readBytes(), PageRotation.degrees(turnsFor(1)))
            if (outcome is PdfPageRotator.Outcome.Rotated) {
                FileOutputStream(destination.fileDescriptor).use { output ->
                    output.write(outcome.bytes)
                    output.flush()
                }
                return arrayOf(PageRange.ALL_PAGES)
            }
        }
        if (allPages && !anyTurn) {
            FileInputStream(file).use { input ->
                FileOutputStream(destination.fileDescriptor).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }
            return arrayOf(PageRange.ALL_PAGES)
        }

        val readDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        readDescriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val document = PdfDocument()
                try {
                    selectedPages.forEachIndexed { outputIndex, pageNumber ->
                        if (cancellationSignal.isCanceled) error("Canceled")
                        renderer.openPage(pageNumber - 1).use { sourcePage ->
                            val width = max(sourcePage.width, 1)
                            val height = max(sourcePage.height, 1)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            try {
                                sourcePage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val page = document.startTurnedPage(width, height, outputIndex + 1, turnsFor(pageNumber))
                                page.canvas.drawBitmap(bitmap, 0f, 0f, null)
                                document.finishPage(page)
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    FileOutputStream(destination.fileDescriptor).use { output ->
                        document.writeTo(output)
                        output.flush()
                    }
                } finally {
                    document.close()
                }
            }
        }
        return compressToFrameworkRanges(selectedPages)
    }

    private fun writeImageSource(
        requestedRanges: Array<PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal
    ): Array<PageRange> {
        val selectedPages = expandRequestedPages(requestedRanges, 1)
        if (selectedPages.isEmpty() || 1 !in selectedPages) {
            destination.fileDescriptor.syncSafe()
            return emptyArray()
        }
        if (cancellationSignal.isCanceled) error("Canceled")

        // Spec §8.23: read the declared size first, then sample while decoding. A 50 MP photo decoded
        // at full size is an out-of-memory crash on a phone, and the page cannot use those pixels.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Failed to decode image")
        val attrs = latestAttributes
        val pageSize = resolvePageSize(attrs, bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = ImageDownsampler.sampleSizeFor(
                sourceWidth = bounds.outWidth,
                sourceHeight = bounds.outHeight,
                pageWidthPoints = pageSize.first,
                pageHeightPoints = pageSize.second
            )
        }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: error("Failed to decode image")
        val margins = resolveMargins(attrs, pageSize.first, pageSize.second)
        val contentWidth = max(pageSize.first - margins.left - margins.right, 1)
        val contentHeight = max(pageSize.second - margins.top - margins.bottom, 1)
        val scale = min(contentWidth.toFloat() / bitmap.width.toFloat(), contentHeight.toFloat() / bitmap.height.toFloat())
        val drawWidth = bitmap.width * scale
        val drawHeight = bitmap.height * scale
        val dx = margins.left + (contentWidth - drawWidth) / 2f
        val dy = margins.top + (contentHeight - drawHeight) / 2f

        val document = PdfDocument()
        try {
            val page = document.startTurnedPage(pageSize.first, pageSize.second, 1, turnsFor(1))
            page.canvas.drawBitmap(bitmap, null, RectF(dx, dy, dx + drawWidth, dy + drawHeight), null)
            document.finishPage(page)
            FileOutputStream(destination.fileDescriptor).use { output ->
                document.writeTo(output)
                output.flush()
            }
        } finally {
            document.close()
            bitmap.recycle()
        }
        return arrayOf(PageRange(0, 0))
    }

    private fun writeTextSource(
        requestedRanges: Array<PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal
    ): Array<PageRange> = writeTextPages(decodeTextFile(file), requestedRanges, destination, cancellationSignal)

    /**
     * Spec §8.30/§8.37: the text of a document this adapter cannot render (Word, Excel, PowerPoint,
     * OpenDocument, EPUB, RTF, HTML, an archive listing, or the readable runs of unknown bytes) laid
     * out on pages. A file with no readable text fails the write with its reason; it never prints a
     * blank page and never claims success.
     */
    private fun writeExtractedSource(
        requestedRanges: Array<PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal
    ): Array<PageRange> {
        val extracted = extractSourceText()
        // The extractor carries a code beside its log sentence, and the code is what a screen can word.
        // 50.85's ninth site: the message was a variable that could only ever be the Arabic sentence.
        if (!extracted.ok) error(extracted.reasonCode.ifBlank { ExtractFailureCodes.NO_PRINTABLE_TEXT })
        return writeTextPages(extracted.text, requestedRanges, destination, cancellationSignal)
    }

    private fun extractSourceText(): DocumentTextExtractor.TextResult {
        if (file.length() > MAX_EXTRACTION_BYTES) {
            return DocumentTextExtractor.TextResult(
                ok = false,
                text = "",
                blocks = 0,
                reason = "الملف أكبر من ${MAX_EXTRACTION_BYTES / (1024 * 1024)} ميغابايت، ولا يمكن قراءة نصه على الهاتف.",
                reasonCode = ExtractFailureCodes.SOURCE_TOO_LARGE_FOR_TEXT
            )
        }
        val bytes = runCatching { file.readBytes() }.getOrElse { error ->
            return DocumentTextExtractor.TextResult(
                ok = false,
                text = "",
                blocks = 0,
                reason = "تعذّرت قراءة الملف: ${error.message ?: error.javaClass.simpleName}",
                reasonCode = ExtractFailureCodes.SOURCE_UNREADABLE
            )
        }
        return DocumentTextExtractor.extract(sourcePlan.kind, bytes)
    }

    /**
     * Spec §8.2: the pages a plain-text file really makes, from the same layout the write uses at the
     * same attributes. A file that cannot be read answers unknown, never a made-up count.
     */
    private fun textPageCount(): Int {
        val text = runCatching { decodeTextFile(file) }.getOrNull()
            ?: return PrintDocumentInfo.PAGE_COUNT_UNKNOWN
        return layoutText(text, latestAttributes).pages.size
    }

    /** Page count for the confirm sheet: how many pages this text makes, or unknown when unreadable. */
    private fun extractedPageCount(): Int {
        val extracted = extractSourceText()
        if (!extracted.ok) return PrintDocumentInfo.PAGE_COUNT_UNKNOWN
        return layoutText(extracted.text, latestAttributes).pages.size
    }

    /** One laid-out text document: the geometry and the lines that fit on each page. */
    private data class TextLayout(
        val pageWidth: Int,
        val pageHeight: Int,
        val margins: MarginsQuad,
        val lineHeight: Int,
        val pages: List<List<String>>
    )

    private fun layoutText(text: String, attributes: PrintAttributes?): TextLayout {
        val pageSize = resolvePageSize(attributes, 595, 842)
        val margins = resolveMargins(attributes, pageSize.first, pageSize.second)
        val metrics = TextPageLayout.lineMetrics(
            pageHeight = pageSize.second,
            marginTop = margins.top,
            marginBottom = margins.bottom,
            fontSpacing = TextPagePreview.textPaint().fontSpacing
        )
        val pages = TextPageSplitter.split(text, metrics.linesPerPage)
        return TextLayout(pageSize.first, pageSize.second, margins, metrics.lineHeight, pages)
    }

    /**
     * Spec §8.2/§8.3: the pages this file will become on paper, for the preview.
     *
     * Same text (the file's own text, or the extractor's), same splitter, same line metrics as the
     * print write. With no print attributes yet it uses the adapter's own fallback: 595 x 842 points,
     * no margins. The print dialog's paper can change the count, so the caller marks it an estimate.
     * A PDF or an image is not a text route and answers [PreviewLayout.ok] = false.
     */
    fun previewLayout(): PreviewLayout {
        if (isPdfSource() || isImageSource()) return PreviewLayout.failed(PreviewLayout.NOT_A_TEXT_ROUTE)
        val text = if (isTextSource()) {
            runCatching { decodeTextFile(file) }.getOrElse {
                Log.w(TAG, "text source unreadable: ${it.message ?: it.javaClass.simpleName}")
                return PreviewLayout.failed(ExtractFailureCodes.SOURCE_UNREADABLE)
            }
        } else {
            val extracted = extractSourceText()
            if (!extracted.ok) {
                return PreviewLayout.failed(
                    extracted.reasonCode.ifBlank { ExtractFailureCodes.NO_PRINTABLE_TEXT }
                )
            }
            extracted.text
        }
        val layout = layoutText(text, null)
        return PreviewLayout(
            ok = true,
            reason = "",
            pageCount = layout.pages.size,
            pageWidth = layout.pageWidth,
            pageHeight = layout.pageHeight,
            marginLeft = layout.margins.left,
            marginTop = layout.margins.top,
            lineHeight = layout.lineHeight,
            pages = layout.pages
        )
    }

    /** What [previewLayout] found. [ok] false means no pages, and [reason] says why. */
    data class PreviewLayout(
        val ok: Boolean,
        val reason: String,
        val pageCount: Int,
        val pageWidth: Int,
        val pageHeight: Int,
        val marginLeft: Int,
        val marginTop: Int,
        val lineHeight: Int,
        val pages: List<List<String>>
    ) {
        companion object {
            const val NOT_A_TEXT_ROUTE = "NOT_A_TEXT_ROUTE"

            fun failed(reason: String) = PreviewLayout(false, reason, 0, 0, 0, 0, 0, 0, emptyList())
        }
    }

    private fun writeTextPages(
        text: String,
        requestedRanges: Array<PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal
    ): Array<PageRange> {
        val layout = layoutText(text, latestAttributes)
        val selectedPages = expandRequestedPages(requestedRanges, layout.pages.size)
        if (selectedPages.isEmpty()) {
            destination.fileDescriptor.syncSafe()
            return emptyArray()
        }
        val paint = TextPagePreview.textPaint()
        val document = PdfDocument()
        try {
            selectedPages.forEachIndexed { outputIndex, sourcePage ->
                if (cancellationSignal.isCanceled) error("Canceled")
                val page = document.startTurnedPage(layout.pageWidth, layout.pageHeight, outputIndex + 1, turnsFor(sourcePage))
                var y = layout.margins.top.toFloat() + layout.lineHeight
                layout.pages[sourcePage - 1].forEach { line ->
                    page.canvas.drawText(line.ifBlank { " " }, layout.margins.left.toFloat(), y, paint)
                    y += layout.lineHeight
                }
                document.finishPage(page)
            }
            FileOutputStream(destination.fileDescriptor).use { output ->
                document.writeTo(output)
                output.flush()
            }
        } finally {
            document.close()
        }
        return compressToFrameworkRanges(selectedPages)
    }

    private fun resolvePageSize(
        attributes: PrintAttributes?,
        fallbackWidth: Int,
        fallbackHeight: Int
    ): Pair<Int, Int> {
        val media = attributes?.mediaSize ?: return fallbackWidth to fallbackHeight
        val width = max((media.widthMils / 1000f * 72f).toInt(), 1)
        val height = max((media.heightMils / 1000f * 72f).toInt(), 1)
        return width to height
    }

    private fun resolveMargins(
        attributes: PrintAttributes?,
        pageWidth: Int,
        pageHeight: Int
    ): MarginsQuad {
        val margins = attributes?.minMargins ?: PrintAttributes.Margins.NO_MARGINS
        val left = max((margins.leftMils / 1000f * 72f).toInt(), 0).coerceAtMost(pageWidth - 1)
        val top = max((margins.topMils / 1000f * 72f).toInt(), 0).coerceAtMost(pageHeight - 1)
        val right = max((margins.rightMils / 1000f * 72f).toInt(), 0).coerceAtMost(pageWidth - 1)
        val bottom = max((margins.bottomMils / 1000f * 72f).toInt(), 0).coerceAtMost(pageHeight - 1)
        return MarginsQuad(left = left, top = top, right = right, bottom = bottom)
    }

    private fun detectPdfPageCount(): Int? {
        val descriptor = runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull() ?: return null
        descriptor.use { pfd ->
            return runCatching {
                PdfRenderer(pfd).use { renderer -> renderer.pageCount }
            }.getOrNull()
        }
    }

    private fun expandRequestedPages(ranges: Array<PageRange>, totalPages: Int): List<Int> {
        if (totalPages <= 0) return emptyList()
        if (ranges.isEmpty()) return (1..totalPages).toList()
        if (ranges.any { it.start == PageRange.ALL_PAGES.start && it.end == PageRange.ALL_PAGES.end }) {
            return (1..totalPages).toList()
        }
        val selected = linkedSetOf<Int>()
        ranges.forEach { range ->
            val start = range.start.coerceAtLeast(0)
            val end = range.end.coerceAtLeast(start)
            for (index in start..end) {
                val page = index + 1
                if (page in 1..totalPages) {
                    selected += page
                }
            }
        }
        return selected.toList().sorted()
    }

    private fun compressToFrameworkRanges(selectedPages: List<Int>): Array<PageRange> {
        if (selectedPages.isEmpty()) return emptyArray()
        var start = selectedPages.first()
        var previous = start
        val result = mutableListOf<PageRange>()
        for (index in 1 until selectedPages.size) {
            val current = selectedPages[index]
            if (current == previous + 1) {
                previous = current
            } else {
                result += PageRange(start - 1, previous - 1)
                start = current
                previous = current
            }
        }
        result += PageRange(start - 1, previous - 1)
        return result.toTypedArray()
    }

    /** Spec §8.2: one decoder for plain text, shared with the facts reader so both count the same text. */
    private fun decodeTextFile(source: File): String = TextSourceText.decode(source.readBytes())

    private fun isPdfSource(): Boolean {
        if (file.extension.equals("pdf", true)) return true
        val signature = readSignature()
        return signature.size >= 4 &&
            signature[0] == 0x25.toByte() &&
            signature[1] == 0x50.toByte() &&
            signature[2] == 0x44.toByte() &&
            signature[3] == 0x46.toByte()
    }

    private fun isImageSource(): Boolean {
        val ext = file.extension.lowercase()
        if (ext == "png" || ext == "jpg" || ext == "jpeg" || ext == "webp" || ext == "bmp") return true
        val signature = readSignature()
        if (signature.size >= 8 &&
            signature[0] == 0x89.toByte() &&
            signature[1] == 0x50.toByte() &&
            signature[2] == 0x4E.toByte() &&
            signature[3] == 0x47.toByte()
        ) return true
        if (signature.size >= 3 &&
            signature[0] == 0xFF.toByte() &&
            signature[1] == 0xD8.toByte() &&
            signature[2] == 0xFF.toByte()
        ) return true
        return false
    }

    private fun isTextSource(): Boolean {
        val ext = file.extension.lowercase()
        if (ext == "txt" || ext == "log" || ext == "csv" || ext == "tsv" || ext == "json" || ext == "xml") return true
        val signature = readSignature()
        if (signature.isEmpty()) return false
        return signature.all { byte ->
            val value = byte.toInt() and 0xFF
            value == 9 || value == 10 || value == 13 || value in 32..126
        }
    }

    private fun readSignature(size: Int = 12): ByteArray {
        return runCatching {
            FileInputStream(file).use { input ->
                val buffer = ByteArray(size)
                val read = input.read(buffer)
                if (read <= 0) ByteArray(0) else buffer.copyOf(read)
            }
        }.getOrDefault(ByteArray(0))
    }

    private companion object {
        /** Reading a whole file to extract its text: 64 MB is far above any printable document. */
        const val MAX_EXTRACTION_BYTES = 64L * 1024 * 1024
    }

    private fun java.io.FileDescriptor.syncSafe() {
        runCatching { sync() }
    }

    private data class MarginsQuad(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )
}
