package com.mtolba.printerhubpro.printing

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
        val reason: String
    )

    fun isDocx(fileName: String, mimeType: String?): Boolean {
        val lowerName = fileName.trim().lowercase(Locale.US)
        if (lowerName.endsWith(".docx")) return true
        return mimeType?.trim()?.equals(DOCX_MIME, ignoreCase = true) == true
    }

    fun extractText(bytes: ByteArray): DocxResult {
        if (bytes.isEmpty()) {
            return DocxResult(success = false, text = "", paragraphs = 0, reason = "الملف فارغ.")
        }
        val documentXml = runCatching { readDocumentXml(bytes) }.getOrElse { error ->
            return DocxResult(
                success = false,
                text = "",
                paragraphs = 0,
                reason = "فشل قراءة حاوية DOCX: ${error.message ?: error.javaClass.simpleName}"
            )
        } ?: return DocxResult(
            success = false,
            text = "",
            paragraphs = 0,
            reason = "لا يحتوي الملف على word/document.xml؛ قد لا يكون ملف DOCX صالحًا."
        )
        val extraction = runCatching { extractFromDocumentXml(documentXml) }.getOrElse { error ->
            return DocxResult(
                success = false,
                text = "",
                paragraphs = 0,
                reason = "فشل تحليل محتوى المستند: ${error.message ?: error.javaClass.simpleName}"
            )
        }
        val text = extraction.first.trimEnd('\n')
        if (text.isBlank()) {
            return DocxResult(
                success = false,
                text = "",
                paragraphs = extraction.second,
                reason = "لا يوجد نص قابل للطباعة داخل المستند (قد يحتوي على صور فقط)."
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
