package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.ImageFormatSniffer
import com.mtolba.printerhubpro.document.SniffedImage
import java.util.Locale

/**
 * Marker the reader puts in `pageSizes` for a page whose size it could not classify, so the
 * estimator can see that something was unknown instead of the page silently disappearing.
 */
const val UNKNOWN_PAGE_SIZE = "UNKNOWN"

/**
 * Pure helpers behind the document reader (spec §32). Kept free of Android so they can be tested on
 * the JVM: the reader itself only renders pages and hands the pixels here.
 */
object PageSizeClassifier {

    /** Standard sizes in PostScript points (1/72 inch), portrait orientation. */
    private val STANDARD = linkedMapOf(
        "A3" to (842 to 1191),
        "A4" to (595 to 842),
        "A5" to (420 to 595),
        "A6" to (298 to 420),
        "Letter" to (612 to 792),
        "Legal" to (612 to 1008),
        "Tabloid" to (792 to 1224),
        "B5" to (499 to 709)
    )

    /**
     * Names the page size, or null when the page does not match a standard size within [tolerancePt].
     * Null means "not one of the sizes I know", never a guess: the caller reports it as unknown.
     */
    fun classify(widthPt: Int, heightPt: Int, tolerancePt: Int = 8): String? {
        if (widthPt <= 0 || heightPt <= 0) return null
        val shortSide = minOf(widthPt, heightPt)
        val longSide = maxOf(widthPt, heightPt)
        return STANDARD.entries.firstOrNull { (_, dims) ->
            kotlin.math.abs(dims.first - shortSide) <= tolerancePt &&
                kotlin.math.abs(dims.second - longSide) <= tolerancePt
        }?.key
    }
}

/**
 * 32.2: the orientation of each page, in order.
 *
 * The reader measured every page's width and height to name its size, and then threw the pair away,
 * so DocumentFacts.pageOrientations was never filled by any real read: the field existed and only
 * tests ever set it. A document whose pages are half landscape was therefore analysed as if it had
 * no orientation at all.
 *
 * A square page has no orientation and is reported as "portrait", because nothing has to be rotated
 * for it. Null when any page was not measured: a list with a hole in it would claim an orientation
 * for a page nobody looked at, and one unknown page is enough to make the whole list a guess.
 */
object PageOrientationList {
    fun of(measured: List<Pair<Int, Int>>): List<String>? {
        if (measured.isEmpty()) return null
        if (measured.any { (width, height) -> width <= 0 || height <= 0 }) return null
        return measured.map { (width, height) -> if (width > height) "landscape" else "portrait" }
    }
}

object ColourSampleDetector {

    /**
     * True when any sampled pixel is clearly not grey. The threshold errs toward calling a page
     * coloured: a false "colour" only makes the warning appear, a false "grey" would hide that the
     * page will lose its colours.
     */
    fun isColour(argbPixels: IntArray, channelSpreadThreshold: Int = 12): Boolean {
        for (pixel in argbPixels) {
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha == 0) continue
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            if (max - min >= channelSpreadThreshold) return true
        }
        return false
    }
}

/**
 * 7e P1: what a structural probe can honestly conclude about a PDF's text layer.
 *
 * The bug this replaces: a raw scan for "/Font" in the first 8 MB. A PDF 1.5+ keeps font
 * dictionaries inside compressed object streams, so a document full of text scanned as "no fonts"
 * and the reader reported every page as image-only. A vector-only page has no fonts either and is not
 * a scan. So the probe answers three ways and the reader never claims "scanned".
 */
object TextLayerProbe {

    enum class TextLayer {
        /** Fonts were found: the document has a text layer, per page unknown. */
        FONTS_PRESENT,

        /** The whole file was read, with no fonts, no object streams and no encryption. */
        NO_TEXT_LAYER,

        /** The file could not be inspected far enough to say anything. */
        UNKNOWN
    }

    fun classify(
        readError: Boolean = false,
        hitByteCap: Boolean = false,
        foundFont: Boolean = false,
        foundObjectStream: Boolean = false,
        encrypted: Boolean = false
    ): TextLayer = when {
        readError -> TextLayer.UNKNOWN
        foundFont -> TextLayer.FONTS_PRESENT
        // Fonts inside compressed object streams are invisible to a byte scan.
        foundObjectStream -> TextLayer.UNKNOWN
        encrypted -> TextLayer.UNKNOWN
        // Stopped at the cap: the rest of the file was never looked at.
        hitByteCap -> TextLayer.UNKNOWN
        else -> TextLayer.NO_TEXT_LAYER
    }
}

/** 7e P1: colour can only be reported when every sampled page rendered. */
object ColourSampleAggregator {

    /**
     * @param perPage one entry per sampled page: true = colour found, false = grey, null = the page
     *   did not render, so nothing is known about it.
     */
    fun colourPages(perPage: List<Boolean?>, sampledPages: Int, totalPages: Int): Int? {
        if (sampledPages < totalPages) return null
        if (perPage.any { it == null }) return null
        return perPage.count { it == true }
    }
}

/**
 * 32.2: the per-page size list the reader hands on.
 *
 * One entry per page, in page order, and a page whose size is not a standard one keeps its place as
 * [UNKNOWN_PAGE_SIZE]. Making the list distinct would let a document that mixes A4 with an unknown
 * size look uniform, and the mixed-size warning would vanish with it.
 */
object PageSizeList {
    fun of(pages: List<Pair<Int, Int>>): List<String> = pages.map { (widthPt, heightPt) ->
        PageSizeClassifier.classify(widthPt, heightPt) ?: UNKNOWN_PAGE_SIZE
    }
}

/**
 * 32.2/38.7: how many pages are blank, or null when that cannot be said.
 *
 * The count is claimed only when every page was rendered and every render succeeded. One page that
 * would not render, or one page past the sampling cap, makes the whole count unknown rather than a
 * smaller number: "2 blank pages" out of 40 read pages would be a claim about a document nobody
 * finished looking at.
 */
object BlankPageCount {
    /**
     * @param perPage one entry per rendered page: true = blank, false = carries ink, null = the page
     *   did not render, so nothing is known about it.
     */
    fun of(perPage: List<Boolean?>, renderedPages: Int, totalPages: Int): Int? {
        if (totalPages <= 0) return null
        if (renderedPages < totalPages) return null
        if (perPage.any { it == null }) return null
        return perPage.count { it == true }
    }
}

/**
 * Spec §8.23/§8.14-§8.16: how much of a photo to decode before printing it.
 *
 * A phone camera photo is 12 to 50 megapixels; decoding it at full size to draw it on one A4 page is
 * hundreds of megabytes of bitmap and an out-of-memory crash on a real device. The decoder can sample
 * while it reads, so the size is chosen before decoding: never below 300 dpi at the page size, and
 * never more pixels than the page can use.
 */
object ImageDownsampler {

    /** Print resolution the sample keeps: below this a photo starts to look soft on paper. */
    const val TARGET_DPI = 300

    /** Pixels needed across [pagePoints] points of paper to reach [TARGET_DPI]. */
    fun targetPixels(pagePoints: Int): Int = (pagePoints.toLong() * TARGET_DPI / 72L).toInt().coerceAtLeast(1)

    /**
     * The power-of-two sample size for the bitmap decoder, so the decoded bitmap still covers the page
     * at [TARGET_DPI]. Returns 1 when the source is already small enough, and never exceeds 32.
     */
    fun sampleSizeFor(sourceWidth: Int, sourceHeight: Int, pageWidthPoints: Int, pageHeightPoints: Int): Int {
        if (sourceWidth <= 0 || sourceHeight <= 0) return 1
        val targetWidth = targetPixels(pageWidthPoints)
        val targetHeight = targetPixels(pageHeightPoints)
        var sample = 1
        while (sample < 32 &&
            sourceWidth / (sample * 2) >= targetWidth &&
            sourceHeight / (sample * 2) >= targetHeight
        ) {
            sample *= 2
        }
        return sample
    }
}
/**
 * Spec §32.2/§8.51: the facts of a document whose text we can read but whose layout we cannot render.
 *
 * The page count is the count the print path will really produce, because both use the same splitter
 * at the same lines-per-page. Nothing here is measured from the original document, and the note the
 * caller shows says so.
 */
object TextDocumentFacts {

    /** The paper this text will actually be laid out on. */
    const val PAGE_SIZE = "A4"

    /**
     * Spec §8.2/§8.43: facts for a document that will print as laid-out text.
     *
     * [metrics] is the layout the print write really uses (TolbaPrintDocumentAdapter.previewLayout), so
     * the page count here is the count the paper receives. This object keeps no second opinion: the
     * 36 pt margins and 12/115% spacing of TextPageMetrics are the print *options* model, and using
     * them here produced a page count the adapter did not agree with.
     */
    fun factsFor(text: String, metrics: TextPageLayout.LineMetrics): DocumentFacts {
        val pages = TextPageSplitter.split(text, metrics.linesPerPage)
        return DocumentFacts(
            totalPages = pages.size,
            selectedPages = null,
            copies = 1,
            duplex = false,
            // The document's own page size was never read, so none is reported: A4 is the paper
            // this text is laid out on, a choice of ours, not a measurement of the file.
            pageSizes = emptyList(),
            scannedPages = null,
            // The text is drawn in black, so the page really carries no colour.
            colourPages = 0
        )
    }
}

/**
 * Spec §8.2: the text a plain-text source will really print.
 *
 * The adapter decodes a plain-text file and the facts reader counts its pages, and the two must read
 * the same characters or the count belongs to a document nobody prints. One decoder, used by both.
 */
object TextSourceText {
    /**
     * Spec §8.41: the charset is decided by [TextDecoder], not assumed. A .txt written on an Arabic
     * Windows machine is Windows-1256, and reading it as UTF-8 prints question marks where the letters
     * were. The reader already decoded that way through DocumentTextExtractor; this keeps that reading
     * now that the text is decoded here, so the printed page carries the characters the screen named.
     */
    fun decoded(bytes: ByteArray): TextDecoder.Decoded = TextDecoder.decode(bytes)

    /** The characters the paper will carry. */
    fun decode(bytes: ByteArray): String = decoded(bytes).text
}

/**
 * Spec §8.2/§8.3/§8.51: how laid-out text becomes pages.
 *
 * The adapter and the confirm sheet must agree on the page count, so the split lives here, once, and
 * both read it. Pure Kotlin: no paint, no canvas, no device.
 */
object TextPageSplitter {

    /** Pages of at most [linesPerPage] lines each. Empty text is one empty page, never zero pages. */
    fun split(text: String, linesPerPage: Int): List<List<String>> {
        val perPage = if (linesPerPage < 1) 1 else linesPerPage
        val lines = text.replace("\r\n", "\n").split('\n')
        return lines.chunked(perPage)
    }
}
/**
 * Spec §8.1/§8.46: what a file is, and how it reaches paper.
 *
 * The app receives whatever the share sheet, the picker or "open with" hands it. This router names the
 * format and gives every format a route to paper. There is no "unsupported" answer: a format the
 * platform cannot render falls back to the text inside it, and a file with no readable text falls back
 * to the readable runs in its bytes, printed with a note that says exactly that. Spec §8.1 asks for
 * real file support and §8.46 forbids claiming a document is supported just because its text can be
 * read, so the plan names the route and the estimator names what that route costs.
 *
 * Pure Kotlin, no Android: the reader supplies the first bytes, this decides the route.
 */
object DocumentTypeRouter {

    enum class Kind(val label: String) {
        PDF("PDF"),
        IMAGE("صورة"),
        HEIC_IMAGE("صورة HEIC"),
        TIFF_IMAGE("صورة TIFF"),
        SVG_IMAGE("صورة SVG"),
        WORD("مستند Word"),
        SHEET("جدول بيانات"),
        SLIDES("عرض شرائح"),
        OPEN_DOCUMENT("مستند OpenDocument"),
        RTF("نص RTF"),
        HTML("صفحة ويب"),
        TEXT("نص عادي"),
        EPUB("كتاب إلكتروني"),
        ARCHIVE("ملف مضغوط"),
        MEDIA("ملف وسائط"),
        UNKNOWN("ملف غير معروف")
    }

    /** How a page gets made. None of these is a refusal. */
    enum class Route {
        /** PdfRenderer renders the real pages. */
        PDF_RENDER,

        /** The platform decoder turns the bytes into a bitmap. */
        IMAGE_RENDER,

        /** The platform decoder can read it, but not in a form we print: a JPEG copy is printed. */
        IMAGE_CONVERT,

        /** Text is read out of the container and laid out on pages. */
        TEXT_EXTRACT,

        /** An archive: its entry names become the printed page. */
        CONTAINER_LISTING,

        /** Nothing better is known: readable runs from the bytes, with a note that says so. */
        TEXT_FALLBACK
    }

    data class Plan(
        val kind: Kind,
        val routes: List<Route>,
        val extension: String,
        val mimeType: String
    ) {
        val primary: Route get() = routes.first()

        /** True when the route keeps the document's own look; false when only its text is printed. */
        val keepsLayout: Boolean get() = primary == Route.PDF_RENDER || primary == Route.IMAGE_RENDER
    }

    private val byExtension: Map<String, Kind> = mapOf(
        "pdf" to Kind.PDF,
        "png" to Kind.IMAGE, "jpg" to Kind.IMAGE, "jpeg" to Kind.IMAGE,
        "webp" to Kind.IMAGE, "bmp" to Kind.IMAGE, "gif" to Kind.IMAGE,
        "heic" to Kind.HEIC_IMAGE, "heif" to Kind.HEIC_IMAGE, "avif" to Kind.HEIC_IMAGE,
        "tif" to Kind.TIFF_IMAGE, "tiff" to Kind.TIFF_IMAGE,
        "svg" to Kind.SVG_IMAGE,
        // Macro-enabled documents and templates are the same package as the plain format: the same
        // word/document.xml, xl/worksheets/*.xml, ppt/slides/slideN.xml and content.xml parts, so the
        // same extractors read them. Naming them here is what keeps the verdict from calling a .docm
        // an archive. xlsb is deliberately absent: it is binary BIFF12, not the OOXML package.
        "docx" to Kind.WORD, "doc" to Kind.WORD, "docm" to Kind.WORD, "dotx" to Kind.WORD,
        "xlsx" to Kind.SHEET, "xls" to Kind.SHEET, "xlsm" to Kind.SHEET, "xltx" to Kind.SHEET,
        "pptx" to Kind.SLIDES, "ppt" to Kind.SLIDES, "pptm" to Kind.SLIDES, "potx" to Kind.SLIDES,
        "odt" to Kind.OPEN_DOCUMENT, "ods" to Kind.OPEN_DOCUMENT, "odp" to Kind.OPEN_DOCUMENT,
        "ott" to Kind.OPEN_DOCUMENT, "ots" to Kind.OPEN_DOCUMENT, "otp" to Kind.OPEN_DOCUMENT,
        "rtf" to Kind.RTF,
        "html" to Kind.HTML, "htm" to Kind.HTML, "xhtml" to Kind.HTML,
        "txt" to Kind.TEXT, "log" to Kind.TEXT, "csv" to Kind.TEXT, "tsv" to Kind.TEXT,
        "md" to Kind.TEXT, "json" to Kind.TEXT, "xml" to Kind.TEXT,
        "yaml" to Kind.TEXT, "yml" to Kind.TEXT, "ini" to Kind.TEXT, "properties" to Kind.TEXT,
        "epub" to Kind.EPUB,
        "zip" to Kind.ARCHIVE, "rar" to Kind.ARCHIVE, "7z" to Kind.ARCHIVE,
        "jar" to Kind.ARCHIVE, "apk" to Kind.ARCHIVE, "gz" to Kind.ARCHIVE, "tar" to Kind.ARCHIVE,
        "mp3" to Kind.MEDIA, "wav" to Kind.MEDIA, "aac" to Kind.MEDIA, "ogg" to Kind.MEDIA,
        "mp4" to Kind.MEDIA, "mov" to Kind.MEDIA, "mkv" to Kind.MEDIA, "avi" to Kind.MEDIA
    )

    private val byMime: Map<String, Kind> = mapOf(
        "application/pdf" to Kind.PDF,
        "image/png" to Kind.IMAGE, "image/jpeg" to Kind.IMAGE, "image/webp" to Kind.IMAGE,
        "image/bmp" to Kind.IMAGE, "image/gif" to Kind.IMAGE,
        "image/heic" to Kind.HEIC_IMAGE, "image/heif" to Kind.HEIC_IMAGE,
        "image/heic-sequence" to Kind.HEIC_IMAGE, "image/avif" to Kind.HEIC_IMAGE,
        "image/tiff" to Kind.TIFF_IMAGE,
        "image/svg+xml" to Kind.SVG_IMAGE,
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to Kind.WORD,
        "application/msword" to Kind.WORD,
        "application/vnd.ms-word.document.macroenabled.12" to Kind.WORD,
        "application/vnd.openxmlformats-officedocument.wordprocessingml.template" to Kind.WORD,
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to Kind.SHEET,
        "application/vnd.ms-excel" to Kind.SHEET,
        "application/vnd.ms-excel.sheet.macroenabled.12" to Kind.SHEET,
        "application/vnd.openxmlformats-officedocument.spreadsheetml.template" to Kind.SHEET,
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to Kind.SLIDES,
        "application/vnd.ms-powerpoint" to Kind.SLIDES,
        "application/vnd.ms-powerpoint.presentation.macroenabled.12" to Kind.SLIDES,
        "application/vnd.openxmlformats-officedocument.presentationml.template" to Kind.SLIDES,
        "application/vnd.oasis.opendocument.text" to Kind.OPEN_DOCUMENT,
        "application/vnd.oasis.opendocument.spreadsheet" to Kind.OPEN_DOCUMENT,
        "application/vnd.oasis.opendocument.presentation" to Kind.OPEN_DOCUMENT,
        "application/vnd.oasis.opendocument.text-template" to Kind.OPEN_DOCUMENT,
        "application/vnd.oasis.opendocument.spreadsheet-template" to Kind.OPEN_DOCUMENT,
        "application/vnd.oasis.opendocument.presentation-template" to Kind.OPEN_DOCUMENT,
        "application/rtf" to Kind.RTF, "text/rtf" to Kind.RTF,
        "text/html" to Kind.HTML, "application/xhtml+xml" to Kind.HTML,
        "application/epub+zip" to Kind.EPUB,
        "application/zip" to Kind.ARCHIVE, "application/x-zip-compressed" to Kind.ARCHIVE,
        "application/x-rar-compressed" to Kind.ARCHIVE,
        "application/x-7z-compressed" to Kind.ARCHIVE
    )

    /** The ordered route chain for a kind. Every chain ends at the byte-level fallback. */
    fun routesFor(kind: Kind): List<Route> = when (kind) {
        Kind.PDF -> listOf(Route.PDF_RENDER, Route.TEXT_FALLBACK)
        Kind.IMAGE -> listOf(Route.IMAGE_RENDER, Route.TEXT_FALLBACK)
        // A phone can decode HEIC/HEIF/AVIF into a bitmap but the print path wants JPEG.
        Kind.HEIC_IMAGE -> listOf(Route.IMAGE_CONVERT, Route.IMAGE_RENDER, Route.TEXT_FALLBACK)
        // BitmapFactory has no TIFF decoder on Android; try the decoder, then read what is readable.
        Kind.TIFF_IMAGE -> listOf(Route.IMAGE_RENDER, Route.TEXT_FALLBACK)
        // SVG is XML: its text is readable even though there is no vector renderer here.
        Kind.SVG_IMAGE -> listOf(Route.TEXT_EXTRACT, Route.TEXT_FALLBACK)
        Kind.WORD, Kind.SHEET, Kind.SLIDES, Kind.OPEN_DOCUMENT, Kind.EPUB ->
            listOf(Route.TEXT_EXTRACT, Route.TEXT_FALLBACK)
        Kind.RTF, Kind.HTML, Kind.TEXT -> listOf(Route.TEXT_EXTRACT, Route.TEXT_FALLBACK)
        Kind.ARCHIVE -> listOf(Route.CONTAINER_LISTING, Route.TEXT_FALLBACK)
        Kind.MEDIA, Kind.UNKNOWN -> listOf(Route.TEXT_FALLBACK)
    }

    fun extensionOf(fileName: String): String {
        val token = fileName.trim().lowercase(Locale.US)
        val dot = token.lastIndexOf('.')
        return if (dot < 0 || dot == token.length - 1) "" else token.substring(dot + 1)
    }

    /**
     * The route plan for one file.
     *
     * [head] is the first bytes of the file, when the caller could read them: a container signature
     * outranks a file name that may be wrong or missing. [head] may be empty, and then the name and
     * the MIME type decide.
     */
    fun plan(fileName: String, mimeType: String = "", head: ByteArray = ByteArray(0)): Plan {
        val ext = extensionOf(fileName)
        val mime = mimeType.trim().lowercase(Locale.US)
        val kind = fromSignature(head) ?: fromNameOrMime(ext, mime, head)
        return Plan(kind = kind, routes = routesFor(kind), extension = ext, mimeType = mime)
    }

    private fun fromNameOrMime(ext: String, mime: String, head: ByteArray): Kind {
        // A zip is only an office document because of its name: the bytes are the same container.
        if (isZip(head)) {
            return byExtension[ext] ?: byMime[mime] ?: Kind.ARCHIVE
        }
        byExtension[ext]?.let { return it }
        byMime[mime]?.let { return it }
        return when {
            mime.startsWith("image/") -> Kind.IMAGE
            mime.startsWith("text/") -> Kind.TEXT
            mime.startsWith("audio/") || mime.startsWith("video/") -> Kind.MEDIA
            isProbablyText(head) -> Kind.TEXT
            else -> Kind.UNKNOWN
        }
    }

    private fun fromSignature(head: ByteArray): Kind? {
        if (head.isEmpty()) return null
        // 8.14: the image magic numbers live in ImageFormatSniffer. This router asks it instead of
        // keeping a second copy of the table, and keeps only the signatures the sniffer does not own
        // (PDF, GIF, BMP, RTF, TIFF, the ftyp media brands and the zip container).
        when (ImageFormatSniffer.sniff(head)) {
            SniffedImage.JPEG, SniffedImage.PNG, SniffedImage.WEBP -> return Kind.IMAGE
            SniffedImage.HEIC -> return Kind.HEIC_IMAGE
            null -> Unit
        }
        if (startsWith(head, "%PDF")) return Kind.PDF
        if (startsWith(head, "GIF8")) return Kind.IMAGE
        if (startsWith(head, "BM") && head.size >= 14) return Kind.IMAGE
        if (startsWith(head, "{\\rtf")) return Kind.RTF
        if (isTiff(head)) return Kind.TIFF_IMAGE
        ftypBrand(head)?.let { brand ->
            return when (brand) {
                "heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1" -> Kind.HEIC_IMAGE
                "avif", "avis" -> Kind.HEIC_IMAGE
                "qt  ", "isom", "mp41", "mp42", "M4V " -> Kind.MEDIA
                else -> null
            }
        }
        if (isZip(head)) return null // the name says which container it is
        return null
    }

    private fun ftypBrand(head: ByteArray): String? {
        if (head.size < 12) return null
        if (ascii(head, 4, 4) != "ftyp") return null
        return ascii(head, 8, 4)
    }

    private fun isTiff(head: ByteArray): Boolean {
        if (head.size < 4) return false
        val a = head[0].toInt() and 0xFF
        val b = head[1].toInt() and 0xFF
        return (a == 0x49 && b == 0x49 && (head[2].toInt() and 0xFF) == 0x2A) ||
            (a == 0x4D && b == 0x4D && (head[2].toInt() and 0xFF) == 0x00)
    }

    private fun isZip(head: ByteArray): Boolean {
        if (head.size < 4) return false
        if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) return false
        val third = head[2].toInt() and 0xFF
        val fourth = head[3].toInt() and 0xFF
        return (third == 3 && fourth == 4) || (third == 5 && fourth == 6) || (third == 7 && fourth == 8)
    }

    /**
     * True when the first bytes look like text: no NUL, and almost every byte is a tab, a line break
     * or printable ASCII. UTF-8 Arabic passes because its bytes are all above 0x7F and only NUL is
     * treated as binary evidence.
     */
    private fun isProbablyText(head: ByteArray): Boolean {
        if (head.isEmpty()) return false
        var control = 0
        for (byte in head) {
            val value = byte.toInt() and 0xFF
            if (value == 0) return false
            if (value < 0x20 && value != 9 && value != 10 && value != 13) control++
        }
        return control * 20 <= head.size
    }

    private fun startsWith(head: ByteArray, token: String, at: Int = 0): Boolean {
        if (head.size < at + token.length) return false
        for (index in token.indices) {
            if (head[at + index] != token[index].code.toByte()) return false
        }
        return true
    }

    private fun ascii(head: ByteArray, at: Int, length: Int): String {
        if (head.size < at + length) return ""
        val builder = StringBuilder(length)
        for (index in 0 until length) {
            builder.append((head[at + index].toInt() and 0xFF).toChar())
        }
        return builder.toString()
    }
}

/**
 * Spec §8.42: the font the extracted text is printed in.
 *
 * The printed text is Arabic most of the time, so the only families offered are ones whose Arabic
 * coverage the app relies on. A requested family that is unknown, or known to be Latin-only, is not
 * used silently: the default is used and the reason is returned in Arabic for the confirm sheet.
 */
enum class TextFontFamily(val androidFamily: String, val coversArabic: Boolean) {
    SANS("sans-serif", true),
    SERIF("serif", true),
    MONO("monospace", true),
    CURSIVE("cursive", false)
}

object TextPageFont {

    val DEFAULT = TextFontFamily.SANS

    /** [family] is what will be drawn; [note] is empty when nothing had to be changed. */
    data class Resolution(val family: TextFontFamily, val note: String) {
        val changed: Boolean get() = note.isNotEmpty()
    }

    fun resolve(requested: String?): Resolution {
        val name = requested?.trim().orEmpty()
        if (name.isEmpty()) return Resolution(DEFAULT, "")
        val match = TextFontFamily.values().firstOrNull {
            it.androidFamily.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true)
        }
        if (match == null) {
            return Resolution(DEFAULT, "الخط \"$name\" غير متاح في التطبيق؛ استُخدم الخط الافتراضي.")
        }
        if (!match.coversArabic) {
            return Resolution(DEFAULT, "الخط \"$name\" لا يغطي الحروف العربية؛ استُخدم الخط الافتراضي.")
        }
        return Resolution(match, "")
    }

    /** Families the user can pick from: only those that keep Arabic letters intact. */
    fun choices(): List<TextFontFamily> = TextFontFamily.values().filter { it.coversArabic }
}

/**
 * Spec §8.43, with the margins of §8.28/§8.44 as its inputs: the size the text is drawn at, and how
 * many lines that leaves on a page.
 *
 * The line count is computed from the font size, the spacing, the paper and the margins, so the page
 * count on the confirm sheet is the count the drawing will produce. A size outside 6 to 72 pt is not
 * silently accepted: it is clamped and the clamp is reported, because a 2 pt page is not a page.
 */
data class TextPageMetrics(
    val fontSizePt: Int = 12,
    val lineSpacingPercent: Int = 115,
    val topMarginPt: Int = 36,
    val bottomMarginPt: Int = 36,
    val leftMarginPt: Int = 36,
    val rightMarginPt: Int = 36,
    val pageHeightPt: Int = A4_HEIGHT_PT,
    val pageWidthPt: Int = A4_WIDTH_PT
) {
    companion object {
        const val MIN_FONT_PT = 6
        const val MAX_FONT_PT = 72
        const val A4_HEIGHT_PT = 842
        const val A4_WIDTH_PT = 595
        const val LETTER_HEIGHT_PT = 792
    }

    /** The size that will actually be drawn, after clamping. */
    val fontPt: Int get() = fontSizePt.coerceIn(MIN_FONT_PT, MAX_FONT_PT)

    /** Height of one line in points, spacing included. */
    val lineHeightPt: Float get() = fontPt * (lineSpacingPercent.coerceAtLeast(100) / 100f)

    /** Height left for text between the top and bottom margins. */
    val textHeightPt: Int get() = (pageHeightPt - topMarginPt - bottomMarginPt).coerceAtLeast(0)

    /** Width left for text between the right and left margins. */
    val textWidthPt: Int get() = (pageWidthPt - leftMarginPt - rightMarginPt).coerceAtLeast(0)

    /** Whole lines that fit on one page. Never zero: a page always holds one line. */
    val linesPerPage: Int
        get() {
            val height = lineHeightPt
            if (height <= 0f) return 1
            return maxOf(1, (textHeightPt / height).toInt())
        }

    /** Empty when the requested size is usable, otherwise what the user is told. */
    val fontSizeNote: String
        get() = if (fontSizePt == fontPt) "" else "حجم الخط $fontSizePt غير مسموح؛ استُخدم $fontPt نقطة."

    fun withFontSize(points: Int): TextPageMetrics = copy(fontSizePt = points)

    fun withMargins(margins: TextPageMargins): TextPageMetrics = copy(
        topMarginPt = margins.topPt,
        bottomMarginPt = margins.bottomPt,
        leftMarginPt = margins.leftPt,
        rightMarginPt = margins.rightPt
    )

    fun landscape(): TextPageMetrics = withOrientation(PageOrientation.LANDSCAPE)
}

/**
 * Spec §8.28 / §8.44: the margins the extracted text is printed inside.
 *
 * Margins are the one setting where a bad value destroys the page: a margin wider than the paper
 * leaves nothing to print on, and a printer cannot show an error for it. So the values are clamped to
 * what still leaves a usable text block, and any clamp is reported in Arabic rather than applied
 * silently.
 */
data class TextPageMargins(
    val topPt: Int = DEFAULT_PT,
    val bottomPt: Int = DEFAULT_PT,
    val leftPt: Int = DEFAULT_PT,
    val rightPt: Int = DEFAULT_PT
) {
    companion object {
        const val DEFAULT_PT = 36

        /** At least one 12 pt line must still fit between top and bottom. */
        const val MIN_TEXT_HEIGHT_PT = 12

        /** An inch: narrower than this and Arabic words break in the middle. */
        const val MIN_TEXT_WIDTH_PT = 72
    }

    data class Normalized(val margins: TextPageMargins, val note: String) {
        val changed: Boolean get() = note.isNotEmpty()
    }

    fun normalized(
        pageWidthPt: Int = TextPageMetrics.A4_WIDTH_PT,
        pageHeightPt: Int = TextPageMetrics.A4_HEIGHT_PT
    ): Normalized {
        val maxVertical = maxOf(0, (pageHeightPt - MIN_TEXT_HEIGHT_PT) / 2)
        val maxHorizontal = maxOf(0, (pageWidthPt - MIN_TEXT_WIDTH_PT) / 2)
        val fixed = TextPageMargins(
            topPt = topPt.coerceIn(0, maxVertical),
            bottomPt = bottomPt.coerceIn(0, maxVertical),
            leftPt = leftPt.coerceIn(0, maxHorizontal),
            rightPt = rightPt.coerceIn(0, maxHorizontal)
        )
        if (fixed == this) return Normalized(this, "")
        return Normalized(
            fixed,
            "الهوامش المطلوبة لا تترك مساحة كافية للنص؛ استُخدمت الهوامش " +
                "${fixed.topPt}/${fixed.bottomPt}/${fixed.leftPt}/${fixed.rightPt} نقطة (أعلى/أسفل/يمين/يسار)."
        )
    }
}

/** Spec §8.33: which way round the text page is printed. */
enum class PageOrientation(val label: String) {
    PORTRAIT("طولي"),
    LANDSCAPE("عرضي")
}

/**
 * Spec §8.33: turning the text page sideways.
 *
 * The paper is swapped, not rotated afterwards: the line count and the text width are recomputed from
 * the new dimensions, so a landscape page really holds landscape lines and the page count changes with
 * it. Rotating a finished portrait page would keep 55 lines on a page that is 247 pt shorter.
 */
fun TextPageMetrics.withOrientation(orientation: PageOrientation): TextPageMetrics = when (orientation) {
    PageOrientation.PORTRAIT -> copy(
        pageHeightPt = maxOf(pageHeightPt, pageWidthPt),
        pageWidthPt = minOf(pageHeightPt, pageWidthPt)
    )
    PageOrientation.LANDSCAPE -> copy(
        pageHeightPt = minOf(pageHeightPt, pageWidthPt),
        pageWidthPt = maxOf(pageHeightPt, pageWidthPt)
    )
}

/** The orientation these dimensions describe. */
val TextPageMetrics.orientation: PageOrientation
    get() = if (pageWidthPt > pageHeightPt) PageOrientation.LANDSCAPE else PageOrientation.PORTRAIT

/** Spec §8.12: how the text page is scaled. */
enum class TextScaleMode(val label: String) {
    ACTUAL("حجم فعلي"),
    PERCENT("نسبة مئوية")
}

/**
 * Spec §8.12: scaling the extracted text on the page.
 *
 * Scaling is applied to the type size, not to a finished bitmap, so the lines are redrawn at the new
 * size and the line count follows. The percentage is held between 50 and 200: below 50 the Arabic
 * letters stop being legible on paper, above 200 a page holds two words. A request outside that range
 * is clamped and said out loud instead of being honoured quietly.
 */
object TextPageScaling {

    const val MIN_PERCENT = 50
    const val MAX_PERCENT = 200

    data class Scaled(val metrics: TextPageMetrics, val percent: Int, val note: String) {
        val changed: Boolean get() = note.isNotEmpty()
    }

    fun scale(base: TextPageMetrics, percent: Int): Scaled {
        val used = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)
        val scaledPt = (base.fontPt * used + 50) / 100
        val metrics = base.withFontSize(scaledPt)
        val notes = mutableListOf<String>()
        if (used != percent) {
            notes += "النسبة $percent خارج المدى $MIN_PERCENT إلى $MAX_PERCENT؛ استُخدمت $used٪."
        }
        if (metrics.fontPt != scaledPt) {
            notes += "حجم الخط بعد التحجيم $scaledPt نقطة خارج المدى المسموح؛ استُخدم ${metrics.fontPt} نقطة."
        }
        return Scaled(metrics, used, notes.joinToString(" "))
    }
}

/**
 * Spec §8.21: fitting the text to a number of pages.
 *
 * "Fit to 2 pages" is answered by shrinking the type until the text really fits, never by cutting the
 * text. If even the smallest allowed type does not fit, the plan says how many pages it will really
 * take rather than promising a page count the printer cannot deliver.
 */
object TextPageFitting {

    data class Fitted(
        val metrics: TextPageMetrics,
        val pages: Int,
        val targetPages: Int,
        val note: String
    ) {
        /** True when the text really fits the pages that were asked for. */
        val fits: Boolean get() = pages <= targetPages
    }

    fun fitToPages(totalLines: Int, targetPages: Int, base: TextPageMetrics): Fitted {
        val lines = totalLines.coerceAtLeast(1)
        val target = targetPages.coerceAtLeast(1)
        val neededPerPage = (lines + target - 1) / target
        val smallest = base.withFontSize(TextPageMetrics.MIN_FONT_PT)

        if (smallest.linesPerPage < neededPerPage) {
            val pages = (lines + smallest.linesPerPage - 1) / smallest.linesPerPage
            return Fitted(
                smallest,
                pages,
                target,
                "النص أطول من أن يُلائم في $target صفحة حتى بأصغر حجم خط؛ سيُطبع على $pages صفحة."
            )
        }

        var chosen = smallest
        for (pt in base.fontPt downTo TextPageMetrics.MIN_FONT_PT) {
            val candidate = base.withFontSize(pt)
            if (candidate.linesPerPage >= neededPerPage) {
                chosen = candidate
                break
            }
        }
        val pages = (lines + chosen.linesPerPage - 1) / chosen.linesPerPage
        val note = if (chosen.fontPt < base.fontPt) {
            "لُوائم النص في $target صفحة بحجم خط ${chosen.fontPt} نقطة بدل ${base.fontPt}."
        } else {
            ""
        }
        return Fitted(chosen, pages, target, note)
    }
}

/** Spec §8.24: the paper the extracted text is laid out on. */
enum class TextPaperSize(val label: String, val widthPt: Int, val heightPt: Int) {
    A4("A4", 595, 842),
    LETTER("Letter", 612, 792),
    A5("A5", 420, 595)
}

/**
 * Spec §8.24: choosing the paper for the text path.
 *
 * The paper is chosen before layout, and the line count follows from it, so the confirm sheet and the
 * drawn page keep agreeing. The current orientation is kept when the paper changes: a landscape job
 * stays landscape on the new sheet instead of silently turning back to portrait.
 */
fun TextPageMetrics.withPaper(paper: TextPaperSize): TextPageMetrics {
    val long = maxOf(paper.widthPt, paper.heightPt)
    val short = minOf(paper.widthPt, paper.heightPt)
    return if (orientation == PageOrientation.LANDSCAPE) {
        copy(pageHeightPt = short, pageWidthPt = long)
    } else {
        copy(pageHeightPt = long, pageWidthPt = short)
    }
}

/** The paper these dimensions describe, or null when they are not one of the offered sheets. */
fun TextPageMetrics.paperSize(): TextPaperSize? {
    val long = maxOf(pageWidthPt, pageHeightPt)
    val short = minOf(pageWidthPt, pageHeightPt)
    return TextPaperSize.values().firstOrNull {
        maxOf(it.widthPt, it.heightPt) == long && minOf(it.widthPt, it.heightPt) == short
    }
}

/**
 * Spec §8.13: turning what the user typed into the pages that will really print.
 *
 * A page range is the one place where a wrong answer is silent: "1-3" on a 2-page file prints two
 * pages and says nothing, and "3-1" prints nothing at all. So every token that cannot be honoured is
 * dropped and reported once, and what comes back is the list the printer will be given, never a
 * promise.
 */
object PageSelection {

    /** [pages] is null when the user asked for everything; [notes] say what was dropped and why. */
    data class Parsed(val pages: List<Int>?, val notes: List<String>) {
        val all: Boolean get() = pages == null
    }

    fun parse(spec: String, totalPages: Int?): Parsed {
        val text = spec.trim()
        if (text.isEmpty()) return Parsed(null, emptyList())

        val notes = mutableListOf<String>()
        val pages = sortedSetOf<Int>()
        val tokens = text.split(',', '،', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return Parsed(null, emptyList())

        for (token in tokens) {
            val dash = token.indexOfFirst { it == '-' || it == '–' || it == '—' }
            if (dash < 0) {
                val page = token.toIntOrNull()
                if (page == null || page < 1) {
                    notes += "تم تجاهل \"$token\": ليس رقم صفحة."
                    continue
                }
                if (totalPages != null && page > totalPages) {
                    notes += "الصفحة $page خارج المستند ($totalPages صفحة) وتم تجاهلها."
                    continue
                }
                pages += page
                continue
            }
            val from = token.substring(0, dash).trim().toIntOrNull()
            val to = token.substring(dash + 1).trim().toIntOrNull()
            if (from == null || to == null || from < 1 || to < 1) {
                notes += "تم تجاهل \"$token\": ليس مدى صفحات."
                continue
            }
            if (from > to) {
                notes += "تم تجاهل \"$token\": بداية المدى بعد نهايته."
                continue
            }
            if (totalPages != null && from > totalPages) {
                notes += "المدى \"$token\" خارج المستند ($totalPages صفحة) وتم تجاهله."
                continue
            }
            val last = if (totalPages != null) minOf(to, totalPages) else to
            if (totalPages != null && to > totalPages) {
                notes += "المدى \"$token\" يتجاوز المستند؛ طُبعت الصفحات حتى $totalPages."
            }
            for (page in from..last) pages += page
        }

        if (pages.isEmpty()) {
            notes += "لم تبقَ صفحات صالحة للطباعة."
            return Parsed(emptyList(), notes.distinct())
        }
        return Parsed(pages.toList(), notes.distinct())
    }
}
