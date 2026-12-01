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
    private val FONT_MARKER = "/Font".toByteArray(Charsets.US_ASCII)
    private val OBJSTM_MARKER = "/ObjStm".toByteArray(Charsets.US_ASCII)
    private val ENCRYPT_MARKER = "/Encrypt".toByteArray(Charsets.US_ASCII)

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
                        // 7e P1: keep the unknown page in the list. Dropping it made a document of
                        // mixed A4 and an unknown size look uniform, so the mixed-size warning vanished.
                        notes += "الصفحة ${index + 1}: مقاس غير معروف (${page.width}×${page.height} نقطة)."
                        sizes += UNKNOWN_PAGE_SIZE
                    } else {
                        sizes += name
                    }
                } finally {
                    page.close()
                }
            }

            val sampled = minOf(pageCount, MAX_COLOUR_SAMPLED_PAGES)
            val colourPerPage = mutableListOf<Boolean?>()
            for (index in 0 until sampled) {
                colourPerPage += pageHasColour(renderer, index)
            }
            if (sampled < pageCount) {
                notes += "تم فحص لون $sampled صفحة من $pageCount؛ الباقي غير مفحوص، فالعدد الكلي غير معلن."
            }
            if (colourPerPage.any { it == null }) {
                notes += "بعض الصفحات لم تُعرض، فلا يمكن الحكم على ألوانها."
            }
            val colourPages = ColourSampleAggregator.colourPages(colourPerPage, sampled, pageCount)

            // 7e P1: never claim "scanned". A vector page has no fonts and is not a scan, and fonts
            // inside object streams are invisible to a byte scan. Only a fully read file with no
            // fonts, no object streams and no encryption supports "no text layer found".
            val scannedPages: Int? = when (val layer = probeTextLayer(context, uri, notes)) {
                TextLayerProbe.TextLayer.NO_TEXT_LAYER -> {
                    notes += "لم يُعثر على نص قابل للاختيار في الملف كاملًا؛ الصفحات قد تكون صورًا، " +
                        "وقد تكون رسومًا متجهة بلا نص. لا ندّعي أنها ممسوحة."
                    pageCount
                }
                TextLayerProbe.TextLayer.FONTS_PRESENT -> {
                    notes += "الملف يحتوي خطوطًا، أي نص قابل للاختيار. تحديد الصفحات التي لا نص فيها يحتاج " +
                        "مكتبة نص PDF غير موجودة في المشروع."
                    null
                }
                TextLayerProbe.TextLayer.UNKNOWN -> {
                    notes += "تعذّر فحص طبقة النص في هذا الملف (ضغط كائنات أو تشفير أو حد القراءة)، فالطبقة غير معروفة."
                    null
                }
            }

            return DocumentReadResult(
                facts = DocumentFacts(
                    totalPages = pageCount,
                    selectedPages = null,
                    copies = 1,
                    duplex = false,
                    pageSizes = sizes,
                    scannedPages = scannedPages,
                    colourPages = colourPages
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

    private fun pageHasColour(renderer: PdfRenderer, index: Int): Boolean? {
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
            // 7e P1: a page that will not render tells us nothing about its colour, so unknown, not
            // grey. Returning false claimed a colour-free page we never looked at.
            null
        } finally {
            page.close()
        }
    }

    /**
     * Cheap structural probe: does the PDF declare any font at all? Reads at most [MAX_PROBE_BYTES]
     * and never claims more than that. Returns null when the file could not be read.
     */
    private fun probeTextLayer(context: Context, uri: Uri, notes: MutableList<String>): TextLayerProbe.TextLayer {
        var hitCap = false
        var foundFont = false
        var foundObjectStream = false
        var encrypted = false
        val readOk = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(64 * 1024)
                var total = 0
                var carry = ByteArray(0)
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    val chunk = carry + buffer.copyOf(read)
                    if (!foundFont && indexOf(chunk, FONT_MARKER) >= 0) foundFont = true
                    if (!foundObjectStream && indexOf(chunk, OBJSTM_MARKER) >= 0) foundObjectStream = true
                    if (!encrypted && indexOf(chunk, ENCRYPT_MARKER) >= 0) encrypted = true
                    carry = if (chunk.size >= FONT_MARKER.size) {
                        chunk.copyOfRange(chunk.size - FONT_MARKER.size, chunk.size)
                    } else {
                        chunk
                    }
                    if (total > MAX_PROBE_BYTES) {
                        hitCap = true
                        break
                    }
                }
                true
            } ?: false
        }.getOrDefault(false)

        val layer = TextLayerProbe.classify(
            readError = !readOk,
            hitByteCap = hitCap,
            foundFont = foundFont,
            foundObjectStream = foundObjectStream,
            encrypted = encrypted
        )
        if (hitCap) notes += "تم فحص أول ${MAX_PROBE_BYTES / (1024 * 1024)} ميغابايت فقط من الملف."
        if (foundObjectStream) notes += "الملف يستخدم كائنات مضغوطة (ObjStm)، فقد تكون الخطوط داخلها."
        if (encrypted) notes += "الملف مشفّر، فلا يمكن فحص محتواه."
        return layer
    }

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
