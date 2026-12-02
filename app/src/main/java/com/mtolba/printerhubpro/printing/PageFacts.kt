package com.mtolba.printerhubpro.printing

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
        "docx" to Kind.WORD, "doc" to Kind.WORD,
        "xlsx" to Kind.SHEET, "xls" to Kind.SHEET,
        "pptx" to Kind.SLIDES, "ppt" to Kind.SLIDES,
        "odt" to Kind.OPEN_DOCUMENT, "ods" to Kind.OPEN_DOCUMENT, "odp" to Kind.OPEN_DOCUMENT,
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
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to Kind.SHEET,
        "application/vnd.ms-excel" to Kind.SHEET,
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to Kind.SLIDES,
        "application/vnd.ms-powerpoint" to Kind.SLIDES,
        "application/vnd.oasis.opendocument.text" to Kind.OPEN_DOCUMENT,
        "application/vnd.oasis.opendocument.spreadsheet" to Kind.OPEN_DOCUMENT,
        "application/vnd.oasis.opendocument.presentation" to Kind.OPEN_DOCUMENT,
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
        if (startsWith(head, "%PDF")) return Kind.PDF
        if (head.size >= 4 && (head[0].toInt() and 0xFF) == 0x89 && startsWith(head, "PNG", at = 1)) return Kind.IMAGE
        if (head.size >= 3 && (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xFF) == 0xD8) return Kind.IMAGE
        if (startsWith(head, "GIF8")) return Kind.IMAGE
        if (startsWith(head, "BM") && head.size >= 14) return Kind.IMAGE
        if (head.size >= 12 && startsWith(head, "RIFF") && ascii(head, 8, 4) == "WEBP") return Kind.IMAGE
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
