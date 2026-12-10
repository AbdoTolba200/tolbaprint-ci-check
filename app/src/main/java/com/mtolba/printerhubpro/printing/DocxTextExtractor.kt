package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.EncodingResult
import com.mtolba.printerhubpro.document.TextEncodingDetector
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * Honest DOCX (Office Open XML) handling: raw .docx bytes are not a printable format for
 * any of our transports (printers render them as garbage pages), so the text is extracted
 * and printed as plain text instead, and failures are refused loudly rather than printed.
 *
 * Pure Kotlin, no external dependencies: reads word/document.xml from the zip container
 * with ZipInputStream and extracts text from <w:t> elements with a minimal namespace-
 * tolerant XML tag scanner (paragraph boundaries on </w:p>, tab/br inside runs). Never
 * throws: failures are reported via [DocxResult.success] = false with a reason.
 */
object DocxTextExtractor {

    private const val DOCX_MIME =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    data class DocxResult(
        val success: Boolean,
        val text: String,
        val paragraphs: Int,
        val reason: String,
        /** Row 8.53: the stable code for this failure, from [ExtractFailureCodes]; empty on success. */
        val reasonCode: String = ""
    )

    fun isDocx(fileName: String, mimeType: String?): Boolean {
        val lowerName = fileName.trim().lowercase(Locale.US)
        if (lowerName.endsWith(".docx")) return true
        return mimeType?.trim()?.equals(DOCX_MIME, ignoreCase = true) == true
    }

    fun extractText(bytes: ByteArray): DocxResult {
        if (bytes.isEmpty()) {
            return DocxResult(
                success = false,
                text = "",
                paragraphs = 0,
                reason = "الملف فارغ.",
                reasonCode = ExtractFailureCodes.EMPTY_FILE
            )
        }
        val documentXml = runCatching { readDocumentXml(bytes) }.getOrElse { error ->
            return DocxResult(
                success = false,
                text = "",
                paragraphs = 0,
                reason = "فشل قراءة حاوية DOCX: ${error.message ?: error.javaClass.simpleName}",
                reasonCode = ExtractFailureCodes.DOCX_CONTAINER_UNREADABLE
            )
        } ?: return DocxResult(
            success = false,
            text = "",
            paragraphs = 0,
            reason = "لا يحتوي الملف على word/document.xml؛ قد لا يكون ملف DOCX صالحًا.",
            reasonCode = ExtractFailureCodes.DOCX_NO_DOCUMENT_XML
        )
        val extraction = runCatching { extractFromDocumentXml(documentXml) }.getOrElse { error ->
            return DocxResult(
                success = false,
                text = "",
                paragraphs = 0,
                reason = "فشل تحليل محتوى المستند: ${error.message ?: error.javaClass.simpleName}",
                reasonCode = ExtractFailureCodes.DOCX_BODY_UNREADABLE
            )
        }
        val text = extraction.first.trimEnd('\n')
        if (text.isBlank()) {
            return DocxResult(
                success = false,
                text = "",
                paragraphs = extraction.second,
                reason = "لا يوجد نص قابل للطباعة داخل المستند (قد يحتوي على صور فقط).",
                reasonCode = ExtractFailureCodes.DOCX_NO_PRINTABLE_TEXT
            )
        }
        return DocxResult(success = true, text = text, paragraphs = extraction.second, reason = "")
    }

    private fun readDocumentXml(bytes: ByteArray): String? {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry: ZipEntry? = zip.nextEntry
            while (entry != null) {
                if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var read: Int
                    while (zip.read(chunk).also { read = it } != -1) {
                        buffer.write(chunk, 0, read)
                    }
                    return buffer.toString("UTF-8")
                }
                entry = zip.nextEntry
            }
        }
        return null
    }

    /**
     * Minimal namespace-tolerant scanner: returns (text, paragraphCount).
     * Text is captured only inside local-name "t" elements; paragraph breaks are emitted
     * for every paragraph end (including empty paragraphs); tab/br/cr are translated only
     * inside runs so that formatting definitions (w:tabs in pPr) do not add noise.
     */
    private fun extractFromDocumentXml(xml: String): Pair<String, Int> {
        val out = StringBuilder(xml.length)
        var paragraphCount = 0
        var runDepth = 0
        var inTextElement = false
        var index = 0
        val length = xml.length

        while (index < length) {
            val ch = xml[index]
            if (ch != '<') {
                if (inTextElement) out.append(ch)
                index++
                continue
            }
            when {
                xml.startsWith("<!--", index) -> {
                    val end = xml.indexOf("-->", index + 4)
                    index = if (end == -1) length else end + 3
                }
                xml.startsWith("<![CDATA[", index) -> {
                    val end = xml.indexOf("]]>", index + 9)
                    val content = if (end == -1) xml.substring(index + 9) else xml.substring(index + 9, end)
                    if (inTextElement) out.append(content)
                    index = if (end == -1) length else end + 3
                }
                xml.startsWith("<?", index) -> {
                    val end = xml.indexOf("?>", index + 2)
                    index = if (end == -1) length else end + 2
                }
                xml.startsWith("<!", index) -> {
                    val end = xml.indexOf('>', index + 2)
                    index = if (end == -1) length else end + 1
                }
                else -> {
                    val tagEnd = findTagEnd(xml, index)
                    if (tagEnd == -1) break
                    val inner = xml.substring(index + 1, tagEnd).trim()
                    index = tagEnd + 1
                    if (inner.isEmpty()) continue
                    val closing = inner.startsWith("/")
                    val selfClosing = !closing && inner.endsWith("/")
                    val core = when {
                        closing -> inner.substring(1).trim()
                        selfClosing -> inner.substring(0, inner.length - 1).trim()
                        else -> inner
                    }
                    val nameToken = core.split(whitespaceRegex)[0]
                    if (nameToken.isEmpty()) continue
                    val localName = nameToken.substringAfterLast(':')
                    when {
                        closing -> when (localName) {
                            "t" -> inTextElement = false
                            "p" -> {
                                paragraphCount++
                                out.append('\n')
                            }
                            "r" -> if (runDepth > 0) runDepth--
                        }
                        selfClosing -> if (!inTextElement) when (localName) {
                            "p" -> {
                                paragraphCount++
                                out.append('\n')
                            }
                            "tab" -> if (runDepth > 0) out.append('\t')
                            "br", "cr" -> if (runDepth > 0) out.append('\n')
                        }
                        else -> when (localName) {
                            "t" -> inTextElement = true
                            "r" -> runDepth++
                        }
                    }
                }
            }
        }
        return Pair(unescapeXml(out.toString()), paragraphCount)
    }

    /** Index of the '>' closing the tag that starts at [start], respecting quoted attribute values. */
    private fun findTagEnd(xml: String, start: Int): Int {
        var index = start + 1
        var quote: Char? = null
        while (index < xml.length) {
            val ch = xml[index]
            when {
                quote != null -> if (ch == quote) quote = null
                ch == '"' || ch == '\'' -> quote = ch
                ch == '>' -> return index
            }
            index++
        }
        return -1
    }

    private val whitespaceRegex = Regex("\\s+")

    private fun unescapeXml(value: String): String {
        if (!value.contains('&')) return value
        val sb = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch != '&') {
                sb.append(ch)
                index++
                continue
            }
            val semi = value.indexOf(';', index + 1)
            if (semi == -1 || semi - index > 10) {
                sb.append(ch)
                index++
                continue
            }
            val entity = value.substring(index + 1, semi)
            val replacement: String? = when {
                entity == "amp" -> "&"
                entity == "lt" -> "<"
                entity == "gt" -> ">"
                entity == "quot" -> "\""
                entity == "apos" -> "'"
                entity.startsWith("#x", ignoreCase = true) ->
                    entity.substring(2).toIntOrNull(16)?.toChar()?.toString()
                entity.startsWith("#") ->
                    entity.substring(1).toIntOrNull()?.toChar()?.toString()
                else -> null
            }
            if (replacement != null) {
                sb.append(replacement)
                index = semi + 1
            } else {
                sb.append(ch)
                index++
            }
        }
        return sb.toString()
    }
}

/**
 * Spec §8.30/§8.31/§8.37: the text inside every document container the router can name.
 *
 * DOCX was the only container this app could read, and XLSX/PPTX were refused outright. This reads
 * the text of Word, Excel, PowerPoint, OpenDocument, EPUB, RTF, HTML and SVG, lists the entries of an
 * archive, and falls back to the readable runs in any other bytes. It never refuses and never claims
 * more than it did: every result carries a note saying what was lost, because text-only printing
 * drops layout, tables, images and colour.
 *
 * Pure Kotlin, no Android and no XML library: the containers are zip files, and the parts that matter
 * are small enough to scan with the same tag reader the DOCX extractor uses.
 */
object DocumentTextExtractor {

    /** A guard against a zip bomb, not a working limit: real documents are far below this. */
    private const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 96 * 1024 * 1024
    private const val MAX_TEXT_CHARS = 2_000_000

    data class TextResult(
        val ok: Boolean,
        /** Printable text. Empty only when [ok] is false. */
        val text: String,
        /** Paragraphs, rows or slides the text came from; 0 when it was not countable. */
        val blocks: Int,
        /** Why nothing could be extracted; empty when [ok]. */
        val reason: String = "",
        /** What the reader lost on the way, in the user's words. Empty when nothing was lost. */
        val note: String = "",
        /**
         * Row 8.53: the stable code for this failure, from [ExtractFailureCodes]; empty on success.
         *
         * [reason] stays for a log and for a host-side refusal that has no screen to word anything; the
         * code is what a screen is given, so the sentence a person reads is built in their language.
         */
        val reasonCode: String = ""
    )

    private val NOTE_TEXT_ONLY =
        "يُطبع النص فقط: التنسيق والجداول والصور والألوان لا تُطبع."
    private val NOTE_SHEET =
        "يُطبع النص فقط: كل صف في سطر، والخلايا مفصولة بعلامة جدولة؛ التنسيق والألوان والصور لا تُطبع."
    private val NOTE_SLIDES =
        "تُطبع الشرائح كنص، شريحة بعد شريحة؛ التخطيط والخلفيات والصور لا تُطبع."
    private val NOTE_ARCHIVE =
        "الملف مضغوط: تُطبع قائمة أسماء الملفات داخله، لا محتواها."

    /**
     * Row 8.56: [fileName] is what the file was called, and the Word reader needs it to name the format
     * it was actually given. It is optional because every other reader answers from the bytes alone, and a
     * caller that has no name gets the neutral wording rather than a format it guessed.
     */
    fun extract(kind: DocumentTypeRouter.Kind, bytes: ByteArray, fileName: String = ""): TextResult {
        if (bytes.isEmpty()) return TextResult(false, "", 0, "الملف فارغ.", reasonCode = ExtractFailureCodes.EMPTY_FILE)
        return when (kind) {
            DocumentTypeRouter.Kind.WORD -> extractWord(bytes, fileName)
            DocumentTypeRouter.Kind.SHEET -> extractSheet(bytes)
            DocumentTypeRouter.Kind.SLIDES -> extractSlides(bytes)
            DocumentTypeRouter.Kind.OPEN_DOCUMENT -> extractOpenDocument(bytes)
            DocumentTypeRouter.Kind.EPUB -> extractEpub(bytes)
            DocumentTypeRouter.Kind.RTF -> extractRtf(bytes)
            DocumentTypeRouter.Kind.HTML -> extractHtml(bytes)
            DocumentTypeRouter.Kind.SVG_IMAGE -> extractSvg(bytes)
            DocumentTypeRouter.Kind.ARCHIVE -> listArchive(bytes)
            DocumentTypeRouter.Kind.TEXT, DocumentTypeRouter.Kind.MEDIA -> {
                val decoded = TextDecoder.decode(bytes)
                fromPlainText(decoded.text, blocks = 0, note = decoded.note)
            }
            // Row 8.53, second half: a PDF and a picture hold no text this app reads, and the branch that
            // ran here scraped the readable runs of their own bytes - a PDF's syntax and its text operators,
            // a JPEG's or a TIFF's header and metadata strings - and returned them as the document, with no
            // note at all. A person who printed a PDF got "/Type /Catalog" on a page that looked like a
            // success, and a person who printed a photo got "JFIF". The workbook reader had the same defect
            // on a broken file; this was the same defect on a class of ordinary ones, so both refuse.
            DocumentTypeRouter.Kind.PDF -> pdfTextRefused()
            DocumentTypeRouter.Kind.IMAGE,
            DocumentTypeRouter.Kind.HEIC_IMAGE,
            DocumentTypeRouter.Kind.TIFF_IMAGE -> imageTextRefused()
            DocumentTypeRouter.Kind.UNKNOWN -> fromPlainText(
                readableRuns(bytes),
                0,
                "لم يُتعرَّف على نوع الملف؛ تُطبع أجزاء النص المقروءة من بايتاته كما هي."
            )
        }
    }

    private fun pdfTextRefused() = TextResult(
        false,
        "",
        0,
        "لا يقرأ التطبيق نصًا من ملف PDF، فلن يُطبع شيء. أرسل الملف إلى طابعة تقبل PDF، أو حوّله إلى صورة.",
        reasonCode = ExtractFailureCodes.PDF_TEXT_UNAVAILABLE
    )

    private fun imageTextRefused() = TextResult(
        false,
        "",
        0,
        "لا يوجد نص يمكن قراءته من صورة، فلن يُطبع شيء. أرسل الصورة إلى طابعة تقبل الصور.",
        reasonCode = ExtractFailureCodes.IMAGE_TEXT_UNAVAILABLE
    )

    // ---- Word ------------------------------------------------------------------------------

    private fun extractWord(bytes: ByteArray, fileName: String): TextResult {
        val docx = DocxTextExtractor.extractText(bytes)
        if (docx.success) return TextResult(true, docx.text, docx.paragraphs, "", NOTE_TEXT_ONLY)
        val ext = fileName.trim().lowercase(Locale.US).substringAfterLast('.', "")
        val label = wordFormatLabel(ext)
        // A legacy .doc is an OLE compound file, not a zip, and its text is not a byte run: Word keeps it
        // in the WordDocument stream as UTF-16LE whenever the document is not plain Latin, so every other
        // byte is 0x00 and a byte-level reader sees nothing at all; on a Latin document the same reader
        // returns the body mixed with the file's own structures (author, template path, style names, and
        // binary runs that happen to be printable). Neither is the document's text, so this refuses with
        // the format named - the same answer OfficePrintPlan.route already gives for the same file -
        // instead of printing runs of binary and calling them text. A printer that advertises
        // application/msword still gets the original bytes: what is refused here is the app's own text
        // claim, not the format.
        //
        // Row 8.56: and it names the format of the file it was actually handed. This sentence was written
        // for a .doc and said "مستند Word قديم (DOC)" whatever arrived, so a macro-enabled .docm or a .dotx
        // template whose text could not be read was told it was an old DOC - a format the app never even
        // tried to read for it, since route() refuses a .doc before extraction starts. The legacy wording
        // now stays with the file it describes.
        val sentence = if (ext == "doc") {
            "مستند Word قديم (DOC): لا يمكن قراءة نصه داخل التطبيق — احفظه بصيغة DOCX أو أرسله PDF، أو استخدم طابعة تقبل ملفات DOC مباشرة."
        } else {
            "$label: تعذّرت قراءة نصه داخل التطبيق — الملف تالف أو محمي بكلمة مرور أو غير مكتمل. أعد حفظه بصيغة DOCX أو أرسله PDF."
        }
        return TextResult(
            false,
            "",
            0,
            sentence,
            reasonCode = ExtractFailureCodes.WORD_TEXT_UNREADABLE
        )
    }

    /**
     * The format names a Word file can arrive under, for a refusal that has to name the one it got.
     *
     * The same names OfficePrintPlan.FORMATS carries: a reader that answers "an old DOC" for a template is
     * the defect this exists to stop, so the two tables have to agree, and the row's test reads both.
     */
    private fun wordFormatLabel(ext: String): String = when (ext) {
        "docm" -> "مستند Word مع ماكرو (DOCM)"
        "dotm" -> "قالب مستند Word مع ماكرو (DOTM)"
        "dotx" -> "قالب مستند Word (DOTX)"
        "docx" -> "مستند Word (DOCX)"
        "doc" -> "مستند Word قديم (DOC)"
        else -> "مستند Word"
    }

    // ---- Excel -----------------------------------------------------------------------------

    /**
     * Row 8.53: a workbook with nothing to read, refused rather than scraped.
     *
     * A workbook is a zip. When it does not open as one, or it opens and holds no worksheet part, there
     * is no cell text - and the fallback that used to run in both cases scraped the archive's own entry
     * names out of the bytes and returned them as the document. A sheet-less workbook printed
     * "xl/workbook.xml" and a run of PK markers as if that were the page: not a wrong sentence, the wrong
     * thing entirely, and it would have gone out looking like a successful print.
     *
     * Structure is not content. The same rule is applied to the deck, OpenDocument and EPUB readers below,
     * which carried the same fallback.
     */
    private fun extractSheet(bytes: ByteArray): TextResult {
        val entries = unzip(bytes) ?: return sheetRefused("الملف ليس حزمة XLSX صالحة.")
        val shared = parseSharedStrings(xmlOf(entries, "xl/sharedStrings.xml"))
        val names = sheetNames(xmlOf(entries, "xl/workbook.xml"))
        val sheets = entries.keys
            .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .sortedWith(compareBy({ it.length }, { it }))
        if (sheets.isEmpty()) return sheetRefused("لا يحتوي الملف على أي ورقة عمل.")

        val out = StringBuilder()
        var rows = 0
        sheets.forEachIndexed { index, path ->
            val parsed = parseSheet(xmlOf(entries, path) ?: return@forEachIndexed, shared)
            if (parsed.isEmpty()) return@forEachIndexed
            val name = names.getOrNull(index) ?: "Sheet ${index + 1}"
            if (out.isNotEmpty()) out.append('\n')
            out.append(name).append('\n')
            parsed.forEach { row ->
                out.append(row).append('\n')
                rows++
            }
        }
        if (out.isBlank()) return sheetRefused("لا يوجد نص داخل الجدول.")
        return TextResult(true, out.toString().trimEnd('\n'), rows, "", NOTE_SHEET)
    }

    /** A workbook with no cell text to read: refused, with the code the screen words. */
    private fun sheetRefused(why: String) =
        TextResult(false, "", 0, why, reasonCode = ExtractFailureCodes.SHEET_NO_TEXT)

    private fun parseSharedStrings(xml: String?): List<String> {
        if (xml.isNullOrBlank()) return emptyList()
        return Regex("<si\\b[^>]*>(.*?)</si>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { match -> textsIn(match.groupValues[1]).joinToString("") }
            .toList()
    }

    private fun sheetNames(xml: String?): List<String> {
        if (xml.isNullOrBlank()) return emptyList()
        return Regex("<sheet\\b[^>]*\\bname=\"([^\"]*)\"")
            .findAll(xml)
            .map { decodeEntities(it.groupValues[1]) }
            .toList()
    }

    private fun parseSheet(xml: String, shared: List<String>): List<String> {
        val rows = mutableListOf<String>()
        Regex("<row\\b[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { row ->
            val cells = mutableListOf<String>()
            Regex("<c\\b([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1])
                .forEach { cell ->
                    val attrs = cell.groupValues[1]
                    val type = attribute(attrs, "t")
                    val value = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
                        .find(cell.groupValues[2])?.groupValues?.get(1).orEmpty()
                    val text = when (type) {
                        "s" -> shared.getOrNull(value.trim().toIntOrNull() ?: -1).orEmpty()
                        "inlineStr" -> textsIn(cell.groupValues[2]).joinToString("")
                        else -> value
                    }
                    cells += decodeEntities(text).trim()
                }
            rows += cells.joinToString("\t")
        }
        return rows
    }

    private fun attribute(attrs: String, name: String): String? {
        return Regex("\\b$name=\"([^\"]*)\"").find(attrs)?.groupValues?.get(1)
    }

    // ---- PowerPoint ------------------------------------------------------------------------

    /** Row 8.53: a deck with no slide text, refused rather than scraped. See [extractSheet]. */
    private fun extractSlides(bytes: ByteArray): TextResult {
        val entries = unzip(bytes) ?: return slidesRefused("الملف ليس حزمة PPTX صالحة.")
        val slides = entries.keys
            .filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
            .sortedBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        if (slides.isEmpty()) return slidesRefused("لا يحتوي الملف على أي شريحة.")
        val out = StringBuilder()
        var used = 0
        slides.forEach { path ->
            val body = textsIn(xmlOf(entries, path) ?: return@forEach).joinToString("\n").trim()
            if (body.isEmpty()) return@forEach
            if (out.isNotEmpty()) out.append("\n\n")
            out.append(body)
            used++
        }
        if (out.isBlank()) return slidesRefused("لا يوجد نص داخل العرض.")
        return TextResult(true, out.toString(), used, "", NOTE_SLIDES)
    }

    private fun slidesRefused(why: String) =
        TextResult(false, "", 0, why, reasonCode = ExtractFailureCodes.SLIDES_NO_TEXT)

    // ---- OpenDocument ----------------------------------------------------------------------

    /** Row 8.53: an OpenDocument with no content part, refused rather than scraped. See [extractSheet]. */
    private fun extractOpenDocument(bytes: ByteArray): TextResult {
        val entries = unzip(bytes) ?: return openDocumentRefused("الملف ليس حزمة OpenDocument صالحة.")
        val content = xmlOf(entries, "content.xml")
            ?: return openDocumentRefused("لا يحتوي الملف على content.xml.")
        val paragraphs = Regex("<text:(?:p|h)\\b[^>]*>(.*?)</text:(?:p|h)>", RegexOption.DOT_MATCHES_ALL)
            .findAll(content)
            // OpenDocument puts the words straight inside the paragraph, not in a text run element.
            .map { match -> decodeEntities(match.groupValues[1].replace(Regex("<[^>]*>"), "")) }
            .toList()
        if (paragraphs.isEmpty()) return openDocumentRefused("لا يوجد نص داخل المستند.")
        return TextResult(true, paragraphs.joinToString("\n"), paragraphs.size, "", NOTE_TEXT_ONLY)
    }

    private fun openDocumentRefused(why: String) =
        TextResult(false, "", 0, why, reasonCode = ExtractFailureCodes.OPENDOCUMENT_NO_TEXT)

    // ---- EPUB ------------------------------------------------------------------------------

    /** Row 8.53: a book with no chapter text, refused rather than scraped. See [extractSheet]. */
    private fun extractEpub(bytes: ByteArray): TextResult {
        val entries = unzip(bytes) ?: return epubRefused("الملف ليس حزمة EPUB صالحة.")
        val chapters = entries.keys
            .filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true) }
            .sorted()
        if (chapters.isEmpty()) return epubRefused("لا يحتوي الكتاب على أي فصل.")
        val parts = mutableListOf<String>()
        chapters.forEach { path ->
            val markup = xmlOf(entries, path)
            if (markup != null) {
                val body = stripMarkup(markup).trim()
                if (body.isNotEmpty()) parts.add(body)
            }
        }
        if (parts.isEmpty()) return epubRefused("لا يوجد نص داخل الكتاب.")
        return TextResult(true, parts.joinToString("\n\n"), parts.size, "", NOTE_TEXT_ONLY)
    }

    private fun epubRefused(why: String) =
        TextResult(false, "", 0, why, reasonCode = ExtractFailureCodes.EPUB_NO_TEXT)

    // ---- RTF -------------------------------------------------------------------------------

    private fun extractRtf(bytes: ByteArray): TextResult {
        val raw = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder(raw.length)
        var index = 0
        var skipGroupDepth = 0
        var depth = 0
        while (index < raw.length) {
            val ch = raw[index]
            when {
                ch == '{' -> {
                    depth++
                    // {\* ...} is a destination we cannot print: skip the whole group.
                    if (index + 2 < raw.length && raw[index + 1] == '\\' && raw[index + 2] == '*') skipGroupDepth = depth
                    index++
                }
                ch == '}' -> {
                    if (skipGroupDepth == depth) skipGroupDepth = 0
                    if (depth > 0) depth--
                    index++
                }
                ch == '\\' -> {
                    val parsed = parseRtfControl(raw, index)
                    index = parsed.next
                    if (skipGroupDepth == 0) out.append(parsed.text)
                }
                else -> {
                    if (skipGroupDepth == 0 && ch != '\r' && ch != '\n') out.append(ch)
                    index++
                }
            }
        }
        val text = out.toString().trim()
        if (text.isBlank()) return TextResult(false, "", 0, "لا يوجد نص داخل ملف RTF.", reasonCode = ExtractFailureCodes.RTF_NO_TEXT)
        return TextResult(true, text, text.count { it == '\n' } + 1, "", NOTE_TEXT_ONLY)
    }

    private class RtfControl(val text: String, val next: Int)

    private fun parseRtfControl(raw: String, start: Int): RtfControl {
        var index = start + 1
        if (index >= raw.length) return RtfControl("", index)
        val next = raw[index]
        if (!next.isLetter()) {
            val replacement = when (next) {
                '\\', '{', '}' -> next.toString()
                '~' -> " "
                '_' -> "-"
                '\'' -> {
                    if (index + 2 < raw.length) {
                        val hex = raw.substring(index + 1, index + 3)
                        index += 2
                        hex.toIntOrNull(16)?.toChar()?.toString() ?: ""
                    } else ""
                }
                else -> ""
            }
            return RtfControl(replacement, index + 1)
        }
        val wordStart = index
        while (index < raw.length && raw[index].isLetter()) index++
        val word = raw.substring(wordStart, index)
        val numberStart = index
        if (index < raw.length && (raw[index] == '-' || raw[index].isDigit())) {
            index++
            while (index < raw.length && raw[index].isDigit()) index++
        }
        val number = raw.substring(numberStart, index).toIntOrNull()
        if (index < raw.length && raw[index] == ' ') index++
        val text = when (word) {
            "par", "line" -> "\n"
            "tab" -> "\t"
            "emdash" -> "—"
            "endash" -> "-"
            "lquote" -> "'"
            "rquote" -> "'"
            "ldblquote" -> "\""
            "rdblquote" -> "\""
            "u" -> number?.let { code ->
                // RTF \u escapes a UTF-16 code unit; a following \'xx is its ANSI stand-in.
                if (code < 0) (code + 65536).toChar().toString() else code.toChar().toString()
            } ?: ""
            else -> ""
        }
        return RtfControl(text, index)
    }

    // ---- HTML / SVG ------------------------------------------------------------------------

    private fun extractHtml(bytes: ByteArray): TextResult {
        val text = stripMarkup(decodeText(bytes)).trim()
        if (text.isBlank()) return TextResult(false, "", 0, "لا يوجد نص داخل الصفحة.", reasonCode = ExtractFailureCodes.PAGE_NO_TEXT)
        return TextResult(true, text, text.count { it == '\n' } + 1, "", NOTE_TEXT_ONLY)
    }

    private fun extractSvg(bytes: ByteArray): TextResult {
        val raw = decodeText(bytes)
        val labels = Regex("<(?:text|tspan|title|desc)\\b[^>]*>(.*?)</(?:text|tspan|title|desc)>", RegexOption.DOT_MATCHES_ALL)
            .findAll(raw)
            .map { decodeEntities(it.groupValues[1].replace(Regex("<[^>]*>"), "")).trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (labels.isEmpty()) return TextResult(false, "", 0, "لا يوجد نص داخل صورة SVG.", reasonCode = ExtractFailureCodes.SVG_NO_TEXT)
        return TextResult(true, labels.joinToString("\n"), labels.size, "", "صورة SVG: يُطبع النص فقط، والرسم نفسه لا يُطبع.")
    }

    // ---- Archive / plain -------------------------------------------------------------------

    private fun listArchive(bytes: ByteArray): TextResult {
        val entries = unzip(bytes) ?: return fromPlainText(readableRuns(bytes), 0, NOTE_ARCHIVE)
        val names = entries.keys.sorted()
        if (names.isEmpty()) return TextResult(false, "", 0, "الملف المضغوط فارغ.", reasonCode = ExtractFailureCodes.ARCHIVE_EMPTY)
        return TextResult(true, names.joinToString("\n"), names.size, "", NOTE_ARCHIVE)
    }

    private fun fromPlainText(text: String, blocks: Int, note: String): TextResult {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return TextResult(false, "", 0, "لا يوجد نص قابل للطباعة في هذا الملف.", reasonCode = ExtractFailureCodes.NO_PRINTABLE_TEXT)
        val capped = if (trimmed.length > MAX_TEXT_CHARS) {
            trimmed.substring(0, MAX_TEXT_CHARS)
        } else {
            trimmed
        }
        val extra = if (capped.length < trimmed.length) "تم قص النص عند $MAX_TEXT_CHARS حرف." else ""
        return TextResult(
            true,
            capped,
            if (blocks > 0) blocks else capped.count { it == '\n' } + 1,
            "",
            listOf(note, extra).filter { it.isNotBlank() }.joinToString(" ")
        )
    }

    private fun decodeText(bytes: ByteArray): String = TextDecoder.decode(bytes).text

    /** Readable runs of at least four printable characters, for bytes we cannot parse. */
    private fun readableRuns(bytes: ByteArray): String {
        val out = StringBuilder()
        val run = StringBuilder()
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            val printable = value == 9 || value == 10 || value == 13 || value in 32..126 || value >= 0xC0
            if (printable) {
                run.append(value.toChar())
            } else {
                if (run.length >= 4) out.append(run).append('\n')
                run.setLength(0)
            }
        }
        if (run.length >= 4) out.append(run).append('\n')
        return out.toString().trim()
    }

    // ---- shared helpers --------------------------------------------------------------------

    /** Entry name to bytes, with size caps so a zip bomb cannot fill the phone. */
    private fun unzip(bytes: ByteArray): Map<String, ByteArray>? {
        return runCatching {
            val entries = linkedMapOf<String, ByteArray>()
            var total = 0
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val buffer = ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        var written = 0
                        var read: Int
                        while (zip.read(chunk).also { read = it } != -1) {
                            written += read
                            if (written > MAX_ENTRY_BYTES) break
                            buffer.write(chunk, 0, read)
                        }
                        total += written
                        if (total > MAX_TOTAL_BYTES) break
                        entries[entry.name] = buffer.toByteArray()
                    }
                    entry = zip.nextEntry
                }
            }
            entries
        }.getOrNull()
    }

    private fun xmlOf(entries: Map<String, ByteArray>, name: String): String? =
        entries[name]?.let { String(it, Charsets.UTF_8) }

    /** Text inside every <t> element, in document order. */
    private fun textsIn(xml: String): List<String> {
        // Word writes <w:t>, PowerPoint writes <a:t>; the namespace prefix is not part of the name.
        return Regex("<(?:[A-Za-z0-9_]+:)?t\\b[^>]*>(.*?)</(?:[A-Za-z0-9_]+:)?t>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { decodeEntities(it.groupValues[1]) }
            .toList()
    }

    private val SCRIPT_OR_STYLE = Regex("(?is)<script\\b.*?</script>|<style\\b.*?</style>")
    private val BLOCK_END = Regex("(?i)<(br|/p|/div|/tr|/h[1-6]|/li|/table|/section|/article)\\b[^>]*>")
    private val ANY_TAG = Regex("(?s)<[^>]*>")

    /** Markup to readable text: drop scripts and styles, keep block breaks as newlines. */
    private fun stripMarkup(markup: String): String {
        val withoutScripts = SCRIPT_OR_STYLE.replace(markup, " ")
        val withBreaks = BLOCK_END.replace(withoutScripts, "\n")
        val plain = ANY_TAG.replace(withBreaks, "")
        val decoded = decodeEntities(plain)
        return decoded
            .replace("\r\n", "\n")
            .lines()
            .joinToString("\n") { it.trim() }
            .replace(Regex("\n{3,}"), "\n\n")
    }

    private fun decodeEntities(value: String): String {
        if (!value.contains('&')) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch != '&') {
                out.append(ch)
                index++
                continue
            }
            val semi = value.indexOf(';', index + 1)
            if (semi == -1 || semi - index > 10) {
                out.append(ch)
                index++
                continue
            }
            val entity = value.substring(index + 1, semi)
            val replacement = when {
                entity == "amp" -> "&"
                entity == "lt" -> "<"
                entity == "gt" -> ">"
                entity == "quot" -> "\""
                entity == "apos" -> "'"
                entity == "nbsp" -> " "
                entity.startsWith("#x", ignoreCase = true) ->
                    entity.substring(2).toIntOrNull(16)?.toChar()?.toString()
                entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.toChar()?.toString()
                else -> null
            }
            if (replacement != null) {
                out.append(replacement)
                index = semi + 1
            } else {
                out.append(ch)
                index++
            }
        }
        return out.toString()
    }
}

/**
 * Spec §8.41: which charset a text file is in, and what the user is told when it is not UTF-8.
 *
 * A .txt from an Arabic Windows machine is Windows-1256, not UTF-8, and reading it as UTF-8 turns the
 * whole page into question marks. The BOM decides when there is one; otherwise the bytes are checked
 * against UTF-8 strictly, then Windows-1256 when they carry Arabic letters, then Latin-1. Whatever is
 * guessed is said out loud in [Decoded.note], because a wrong guess shows on paper.
 */
object TextDecoder {

    data class Decoded(
        val text: String,
        /** The charset the bytes were read with, e.g. "UTF-8", "UTF-16LE", "windows-1256". */
        val charset: String,
        /** True when the file started with a byte order mark that was stripped. */
        val hadBom: Boolean,
        /** Replacement characters left in the text: letters the chosen charset could not map. */
        val substituted: Int,
        /** What the user must be told about the reading; empty when the file was plain UTF-8. */
        val note: String
    )

    private const val NOTE_ARABIC_FALLBACK =
        "الملف ليس بترميز UTF-8؛ قُرئ بترميز Windows-1256 لأن بايتاته عربية، وقد تظهر بعض الحروف غير صحيحة."
    private const val NOTE_LATIN_FALLBACK =
        "الملف ليس بترميز UTF-8؛ قُرئ بترميز Latin-1، وقد تظهر بعض الحروف غير صحيحة."
    private const val NOTE_SUBSTITUTED =
        "بعض الحروف لم يُتعرَّف عليها في ترميز الملف، فطُبعت كعلامة بديلة."

    fun decode(bytes: ByteArray): Decoded {
        if (bytes.isEmpty()) return Decoded("", "UTF-8", false, 0, "")

        // 8.41: the evidence rule lives in TextEncodingDetector, so this decoder asks it rather than
        // repeating the BOM table. That is also what names a UTF-32 file as UTF-32: the old code saw
        // the FF FE of a UTF-32LE file and read the whole page as UTF-16 with a NUL after every letter.
        when (val evidence = TextEncodingDetector.detect(bytes)) {
            is EncodingResult.Detected -> {
                val text = TextEncodingDetector.decode(bytes, evidence.charset, evidence.bomLength)
                if (text != null) {
                    return finish(text, evidence.charset, evidence.basis == "BOM", "")
                }
                // A head cut inside a character is not decodable as the charset it was named for:
                // fall through to the guess below, which says what it assumed.
            }
            is EncodingResult.Unknown -> Unit
        }

        if (isStrictUtf8(bytes)) {
            return finish(String(bytes, Charsets.UTF_8), "UTF-8", false, "")
        }

        val arabic = decodeOrNull(bytes, "windows-1256")
        if (arabic != null && containsArabic(arabic)) {
            return finish(arabic, "windows-1256", false, NOTE_ARABIC_FALLBACK)
        }
        return finish(String(bytes, Charsets.ISO_8859_1), "ISO-8859-1", false, NOTE_LATIN_FALLBACK)
    }

    private fun finish(text: String, charset: String, hadBom: Boolean, note: String): Decoded {
        val substituted = text.count { it == '\uFFFD' }
        val all = when {
            substituted == 0 -> note
            note.isBlank() -> NOTE_SUBSTITUTED
            else -> "$note $NOTE_SUBSTITUTED"
        }
        return Decoded(text, charset, hadBom, substituted, all)
    }

    /** True only when every byte sequence is a well formed UTF-8 sequence: no guessing, no repairs. */
    fun isStrictUtf8(bytes: ByteArray): Boolean {
        var index = 0
        while (index < bytes.size) {
            val first = bytes[index].toInt() and 0xFF
            val extra = when {
                first <= 0x7F -> 0
                first in 0xC2..0xDF -> 1
                first in 0xE0..0xEF -> 2
                first in 0xF0..0xF4 -> 3
                else -> return false
            }
            if (index + extra >= bytes.size) return false
            for (offset in 1..extra) {
                val next = bytes[index + offset].toInt() and 0xFF
                if (next < 0x80 || next > 0xBF) return false
            }
            index += extra + 1
        }
        return true
    }

    private fun decodeOrNull(bytes: ByteArray, charsetName: String): String? =
        runCatching { String(bytes, charset(charsetName)) }.getOrNull()

    private fun charset(name: String): java.nio.charset.Charset = java.nio.charset.Charset.forName(name)

    /** True when the text has at least one Arabic letter, so Windows-1256 is the better guess than Latin-1. */
    private fun containsArabic(text: String): Boolean =
        text.any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' }
}
