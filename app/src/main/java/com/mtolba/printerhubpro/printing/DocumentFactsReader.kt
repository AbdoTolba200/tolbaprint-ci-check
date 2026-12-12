package com.mtolba.printerhubpro.printing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.mtolba.printerhubpro.core.BlankPageDetector
import java.io.ByteArrayOutputStream
import java.io.InputStream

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
    val notes: List<String>,
    /** Arabic name of the format, so the confirm screen can say what the file is (spec §8.1). */
    val label: String = "",
    /**
     * True when the file could not be read as its own format and only its text will print. The note
     * that says so is not enough: the claim is what the next layer reads.
     */
    val degraded: Boolean = false,
    /**
     * 8.31/8.32: the label of a legacy binary Office file this app cannot read, or "" when the file is
     * not one. Decided in [DocumentFactsReader.read] from the name and the first bytes, and carried here
     * so the claim on this read gives the same answer as the pre-send verdict.
     */
    val legacyBinaryLabel: String = "",
    /**
     * Row 7.2: whether colour was SEEN. true as soon as any sampled page carried colour, even when
     * only some pages were sampled; false only when every page was sampled and rendered and none had
     * colour; null when it cannot be told. Never false on a partly sampled document.
     */
    val colourSeen: Boolean? = null
) {
    /**
     * Spec §8.46: the claim this read supports. A degraded read never claims the format the file was
     * named as, so a photo that failed to decode is not offered as a photo.
     */
    fun claimFor(originalKind: DocumentTypeRouter.Kind): FormatClaims.Claim =
        FormatClaims.claimFor(
            if (degraded) DocumentTypeRouter.Kind.TEXT else originalKind,
            legacyBinaryLabel
        )

    /** Spec §29.2: whether duplex changes this document at all. One page cannot. */
    val duplexRelevant: Boolean get() = (facts.totalPages ?: 0) > 1

    /** Spec §29.2: the paper this document asks for; empty when it does not constrain the tray. */
    val mediaNeeds: List<String>
        get() = facts.pageSizes.filterNot { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }.distinct()

    /** Spec §29.2: colour need; null when the reader could not tell, never a guess. */
    val colourNeed: Boolean? get() = colourSeen ?: facts.colourPages?.let { it > 0 }
}

object DocumentFactsReader {

    /**
     * Rendering more pages than this to sample colour and blankness is not worth the time on a phone.
     * 32.2: the same cap now governs both, so one render per page answers both questions.
     */
    private const val MAX_SAMPLED_PAGES = 20

    /**
     * 32.2: how wide a page is rendered for that sample. At 400 px across an A4 page one pixel is
     * about half a millimetre, so a page number or a footer rule lands on a pixel and the page is not
     * called blank. The old 48 px colour thumbnail erased whole lines of text.
     */
    private const val RENDER_WIDTH_PX = 400
    private const val MAX_PROBE_BYTES = 8 * 1024 * 1024
    private val FONT_MARKER = "/Font".toByteArray(Charsets.US_ASCII)
    private val OBJSTM_MARKER = "/ObjStm".toByteArray(Charsets.US_ASCII)
    private val ENCRYPT_MARKER = "/Encrypt".toByteArray(Charsets.US_ASCII)

    /** Reading more than this into memory to extract text is not worth it on a phone. */
    private const val MAX_TEXT_SOURCE_BYTES = 64 * 1024 * 1024
    private const val HEAD_BYTES = 512

    /**
     * Spec §8.1/§32.2: the facts for any file, not only a PDF.
     *
     * The format is named from the file's own first bytes, then the file is read the way that format
     * is read: PDF through PdfRenderer, an image through the bitmap decoder, everything else through
     * the text extractor. A format the platform cannot render still gets facts, from its text.
     */
    fun read(context: Context, uri: Uri, fileName: String = "", mimeType: String = ""): DocumentReadResult {
        val notes = mutableListOf<String>()
        val name = fileName.ifBlank { uri.lastPathSegment?.substringAfterLast('/').orEmpty() }
        val mime = mimeType.ifBlank {
            runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        }
        val head = readHead(context, uri)
        val plan = DocumentTypeRouter.plan(name, mime, head)
        // 8.31/8.32: the legacy binary label is decided here, where the name and the first bytes are both
        // in hand, and carried on the result so the claim answers the way the verdict does.
        val legacy = SourceFormatPolicy.legacyBinaryLabel(name, head).orEmpty()
        return when (plan.primary) {
            DocumentTypeRouter.Route.PDF_RENDER -> readPdf(context, uri, notes)
            DocumentTypeRouter.Route.IMAGE_RENDER,
            DocumentTypeRouter.Route.IMAGE_CONVERT -> readImage(context, uri, plan, notes)
            else -> readText(context, uri, plan, notes)
        }.copy(legacyBinaryLabel = legacy)
    }

    /** Spec §8.18/§8.22: an image is one page, and its pixels are not a paper size. */
    private fun readImage(
        context: Context,
        uri: Uri,
        plan: DocumentTypeRouter.Plan,
        notes: MutableList<String>
    ): DocumentReadResult {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val decoded = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            bounds.outWidth > 0 && bounds.outHeight > 0
        }.getOrDefault(false)
        if (!decoded) {
            notes += "تعذّر فكّ ${plan.kind.label} على هذا الجهاز؛ سأقرأ ما يمكن قراءته من محتواها النصي."
            return readText(context, uri, plan, notes).copy(
                degraded = true,
                label = "نص مستخرج من ${plan.kind.label}"
            )
        }
        if (plan.kind == DocumentTypeRouter.Kind.HEIC_IMAGE) notes += SourceFormatPolicy.CONVERSION_NOTE
        notes += "الصورة صفحة واحدة (${bounds.outWidth}×${bounds.outHeight} بكسل) وستُحجَّم لتناسب الورقة المختارة."
        return DocumentReadResult(
            facts = DocumentFacts(
                totalPages = 1,
                selectedPages = null,
                copies = 1,
                duplex = false,
                // Pixels are not a paper size, so the paper is the user's choice, not a reading.
                pageSizes = emptyList(),
                scannedPages = null,
                colourPages = null
            ),
            notes = notes,
            label = plan.kind.label
        )
    }

    /** Spec §8.30/§32.2: facts for a document whose text we can read but whose layout we cannot render. */
    private fun readText(
        context: Context,
        uri: Uri,
        plan: DocumentTypeRouter.Plan,
        notes: MutableList<String>
    ): DocumentReadResult {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { readCapped(it, MAX_TEXT_SOURCE_BYTES) }
        }.getOrNull()
        if (bytes == null) {
            return unknown(
                "الملف أكبر من ${MAX_TEXT_SOURCE_BYTES / (1024 * 1024)} ميغابايت، ولا يمكن قراءة نصه على الهاتف.",
                notes
            )
        }
        if (bytes.isEmpty()) return unknown("الملف فارغ.", notes)
        // Spec §8.2: plain text is decoded by the one decoder the write path uses; every other
        // container is read by the extractor the write path calls for the same kind.
        val text = if (plan.kind == DocumentTypeRouter.Kind.TEXT) {
            // Spec §8.41: a guess about the charset is repeated here. The page is printed in
            // whatever charset this chose, so the screen says so, as the extractor path below does.
            val decoded = TextSourceText.decoded(bytes)
            if (decoded.note.isNotBlank()) notes += decoded.note
            decoded.text
        } else {
            val extracted = DocumentTextExtractor.extract(plan.kind, bytes)
            if (!extracted.ok) return unknown(extracted.reason, notes)
            if (extracted.note.isNotBlank()) notes += extracted.note
            extracted.text
        }
        // 8.55: the note follows the conversion the send path will take, from the same memoized call, so a deck
        // that will be drawn says so and a deck that will not says why - never the other way round.
        notes += com.mtolba.printerhubpro.document.OfficeReadNotes.forKind(
            plan.kind,
            bytes,
            if (plan.kind == DocumentTypeRouter.Kind.SLIDES) {
                com.mtolba.printerhubpro.document.SlideDeckForPrint.result(
                    bytes,
                    java.io.File(context.cacheDir, com.mtolba.printerhubpro.document.SlideDeckForPrint.OUT_DIR)
                )
            } else {
                null
            }
        )
        notes += "يُطبع النص على ورق A4، وقد تضيف الطابعة هوامشها؛ التنسيق الأصلي غير محفوظ."
        return DocumentReadResult(
            // The page count comes from the layout the print write uses, so it is the count the paper
            // receives instead of a second estimate that could disagree with it.
            facts = TextDocumentFacts.factsFor(
                text,
                TextPageLayout.lineMetrics(
                    pageHeight = 842,
                    marginTop = 0,
                    marginBottom = 0,
                    fontSpacing = TextPagePreview.textPaint().fontSpacing
                )
            ),
            notes = notes,
            label = plan.kind.label
        )
    }

    private fun readHead(context: Context, uri: Uri): ByteArray {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(HEAD_BYTES)
                val read = stream.read(buffer)
                if (read <= 0) ByteArray(0) else buffer.copyOf(read)
            }
        }.getOrNull() ?: ByteArray(0)
    }

    /** Reads at most [maxBytes]; null when the file is bigger, so nothing is silently truncated. */
    private fun readCapped(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (out.size() + read > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun readPdf(context: Context, uri: Uri, notes: MutableList<String>): DocumentReadResult {
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: return unknown("تعذّر فتح الملف.", notes)
            renderer = PdfRenderer(descriptor)
            val pageCount = renderer.pageCount
            if (pageCount <= 0) return unknown("الملف لا يحتوي صفحات.", notes)

            // 32.2: the per-page sizes come from the pure classifier, one entry per page in order.
            val measured = mutableListOf<Pair<Int, Int>>()
            for (index in 0 until pageCount) {
                val page = renderer.openPage(index)
                try {
                    measured += page.width to page.height
                } finally {
                    page.close()
                }
            }
            val sizes = PageSizeList.of(measured)
            sizes.forEachIndexed { index, name ->
                if (name == UNKNOWN_PAGE_SIZE) {
                    // 7e P1: keep the unknown page in the list. Dropping it made a document of mixed
                    // A4 and an unknown size look uniform, so the mixed-size warning vanished.
                    val (widthPt, heightPt) = measured[index]
                    notes += "الصفحة ${index + 1}: مقاس غير معروف ($widthPt×$heightPt نقطة)."
                }
            }

            val sampled = minOf(pageCount, MAX_SAMPLED_PAGES)
            val colourPerPage = mutableListOf<Boolean?>()
            val blankPerPage = mutableListOf<Boolean?>()
            for (index in 0 until sampled) {
                val (colour, blank) = renderSample(renderer, index)
                colourPerPage += colour
                blankPerPage += blank
            }
            if (sampled < pageCount) {
                notes += "تم فحص $sampled صفحة من $pageCount؛ الباقي غير مفحوص، فالعدد الكلي غير معلن."
            }
            if (colourPerPage.any { it == null }) {
                notes += "بعض الصفحات لم تُعرض، فلا يمكن الحكم على ألوانها."
            }
            if (blankPerPage.any { it == null }) {
                notes += "بعض الصفحات لم تُعرض، فلا يمكن الحكم على خلوّها."
            }
            val colourPages = ColourSampleAggregator.colourPages(colourPerPage, sampled, pageCount)
            // 32.2: the blank count is a fact the reader can now report, and only when it is whole.
            val blankPages = BlankPageCount.of(blankPerPage, sampled, pageCount)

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
                    colourPages = colourPages,
                    blankPages = blankPages,
                    // 32.2: the same measurements that name each page's size also say which way up it
                    // is, so a mixed-orientation document is a fact rather than something nobody read.
                    pageOrientations = PageOrientationList.of(measured)
                ),
                notes = notes,
                colourSeen = ColourSeenVerdict.of(colourPerPage, sampled, pageCount)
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

    /**
     * 32.2: one render per page, two facts taken from it.
     *
     * The page is rendered at [RENDER_WIDTH_PX] rather than the old 48 px square, because blankness
     * cannot be judged from a thumbnail that loses the ink. Colour keeps the rule it always had - any
     * pixel that is clearly not grey makes the page coloured - and now sees more pixels, which only
     * moves it in the safe direction the comment above describes.
     *
     * A page that will not render returns null for both: 7e P1, unknown is never grey, and unknown is
     * never blank.
     */
    private fun renderSample(renderer: PdfRenderer, index: Int): Pair<Boolean?, Boolean?> {
        val page = renderer.openPage(index)
        return try {
            val width = RENDER_WIDTH_PX
            val height = (RENDER_WIDTH_PX * page.height.toDouble() / page.width.coerceAtLeast(1))
                .toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                ColourSampleDetector.isColour(pixels) to BlankPageDetector.isBlank(pixels)
            } finally {
                bitmap.recycle()
            }
        } catch (error: Throwable) {
            null to null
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
