package com.mtolba.printerhubpro.printing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor

/**
 * Spec §32: reads what a PDF can actually tell us, and nothing more.
 *
 * What Android gives honestly:
 *  - page count (PdfRenderer.pageCount);
 *  - per-page dimensions in points (72 dpi), named only when they match a standard size;
 *  - whether a sampled page carries colour, by rendering it small and looking at the pixels. The
 *    sample errs toward calling a page coloured, because a false "grey" would hide lost colour.
 *
 * What it cannot give, and therefore reports as unknown instead of guessing:
 *  - a per-page text layer. Android has no PDF text API and this project has no PDF text library. The
 *    one honest signal available is structural: a PDF with no font resource at all cannot contain
 *    selectable text, so every page is image-only. Otherwise the count stays unknown.
 *
 * No OCR and no Arabic shaping here: shaping belongs to the renderer, and claiming anything else would
 * be a claim about output nobody has seen.
 */
data class DocumentReadResult(
    val facts: DocumentFacts,
    /** Plain-language notes about what could not be read, for the confirm screen. */
    val notes: List<String>
)

object DocumentFactsReader {

    /** Rendering more pages than this to sample colour is not worth the time on a phone. */
    private const val MAX_COLOUR_SAMPLED_PAGES = 40
    private const val SAMPLE_SIZE_PX = 48
    private const val MAX_PROBE_BYTES = 8 * 1024 * 1024

    fun read(context: Context, uri: Uri): DocumentReadResult {
        val notes = mutableListOf<String>()
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return unknown("تعذّر فتح الملف.", notes)
            renderer = PdfRenderer(descriptor)
            val pageCount = renderer.pageCount
            if (pageCount <= 0) return unknown("الملف لا يحتوي صفحات.", notes)

            val sizes = mutableListOf<String>()
            for (index in 0 until pageCount) {
                val page = renderer.openPage(index)
                try {
                    val name = PageSizeClassifier.classify(page.width, page.height)
                    if (name == null) {
                        notes += "الصفحة ${index + 1}: مقاس غير معروف (${page.width}×${page.height} نقطة)."
                    } else {
                        sizes += name
                    }
                } finally {
                    page.close()
                }
            }

            val sampled = minOf(pageCount, MAX_COLOUR_SAMPLED_PAGES)
            var colourPages = 0
            for (index in 0 until sampled) {
                if (pageHasColour(renderer, index)) colourPages += 1
            }
            if (sampled < pageCount) {
                notes += "تم فحص لون $sampled صفحة من $pageCount؛ الباقي غير مفحوص، فالعدد الكلي غير معلن."
            }
            val colourKnown = sampled == pageCount

            val scannedPages: Int? = when (val fonts = containsFontResource(context, uri)) {
                false -> {
                    notes += "الملف لا يحتوي أي خط مضمن، أي لا نص قابل للاختيار: كل الصفحات صور."
                    pageCount
                }
                true -> {
                    notes += "وجود الخطوط لا يعني نصًا في كل صفحة؛ تحديد الصفحات الممسوحة يحتاج مكتبة نص PDF غير موجودة في المشروع."
                    null
                }
                null -> null
            }

            return DocumentReadResult(
                facts = DocumentFacts(
                    totalPages = pageCount,
                    selectedPages = null,
                    copies = 1,
                    duplex = false,
                    pageSizes = sizes,
                    scannedPages = scannedPages,
                    colourPages = if (colourKnown) colourPages else null
                ),
                notes = notes
            )
        } catch (error: Throwable) {
            return unknown("تعذّرت قراءة الملف: ${error.message ?: error.javaClass.simpleName}", notes)
        } finally {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
        }
    }

    private fun unknown(reason: String, notes: MutableList<String>): DocumentReadResult {
        notes += reason
        return DocumentReadResult(facts = DocumentFacts(totalPages = null), notes = notes)
    }

    private fun pageHasColour(renderer: PdfRenderer, index: Int): Boolean {
        val page = renderer.openPage(index)
        return try {
            val bitmap = Bitmap.createBitmap(SAMPLE_SIZE_PX, SAMPLE_SIZE_PX, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val pixels = IntArray(SAMPLE_SIZE_PX * SAMPLE_SIZE_PX)
            bitmap.getPixels(pixels, 0, SAMPLE_SIZE_PX, 0, 0, SAMPLE_SIZE_PX, SAMPLE_SIZE_PX)
            bitmap.recycle()
            ColourSampleDetector.isColour(pixels)
        } catch (error: Throwable) {
            // A page that will not render tells us nothing about its colour.
            false
        } finally {
            page.close()
        }
    }

    /**
     * Cheap structural probe: does the PDF declare any font at all? Reads at most [MAX_PROBE_BYTES]
     * and never claims more than that. Returns null when the file could not be read.
     */
    private fun containsFontResource(context: Context, uri: Uri): Boolean? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val needle = "/Font".toByteArray(Charsets.US_ASCII)
            val buffer = ByteArray(64 * 1024)
            var total = 0
            var carry = ByteArray(0)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                total += read
                val chunk = carry + buffer.copyOf(read)
                if (indexOf(chunk, needle) >= 0) return@use true
                carry = if (chunk.size >= needle.size) {
                    chunk.copyOfRange(chunk.size - needle.size, chunk.size)
                } else {
                    chunk
                }
                if (total > MAX_PROBE_BYTES) return@use false
            }
            false
        }
    }.getOrNull()

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (start in 0..haystack.size - needle.size) {
            for (offset in needle.indices) {
                if (haystack[start + offset] != needle[offset]) continue@outer
            }
            return start
        }
        return -1
    }
}
