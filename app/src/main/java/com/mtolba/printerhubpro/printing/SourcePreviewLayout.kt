package com.mtolba.printerhubpro.printing

import android.util.Log
import java.io.File
import java.io.FileInputStream

/**
 * What a text or Office source becomes on paper, for the preview.
 *
 * This file used to be the adapter the platform's print dialog talked to: it laid a document out for the dialog
 * and wrote the dialog's pages. That whole path left the tree, because nothing could reach it (the only thing that
 * ever handed a document to the dialog was a dispatcher object no code constructed), so what is left is the half a
 * person actually sees: how many pages a text or Office file makes, and where the lines fall on each page.
 *
 * The page count here is the number the confirm screen shows and the number a job row carries, so it is read from
 * the same text, through the same splitter, at the same line metrics the direct send's layout uses. The print
 * dialog's paper can change the count on the framework path; that path is gone, so this answers for the paper the
 * app prints on: 595 by 842 points, no margins.
 *
 * It is a class and not an object because it is bound to one source file, and it is called once per picked file.
 */
private const val TAG = "SourcePreviewLayout"

class SourcePreviewLayout(private val file: File) {

    /** Spec §8.1: what this file is, decided from its own first bytes, so no format is turned away. */
    private val sourcePlan: DocumentTypeRouter.Plan by lazy {
        DocumentTypeRouter.plan(file.name, "", readSignature(64))
    }

    /**
     * Spec §8.2/§8.3: the pages this file will become on paper, for the preview.
     *
     * Same text (the file's own text, or the extractor's), same splitter, same line metrics as the send.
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
        val layout = layoutText(text)
        return PreviewLayout(
            ok = true,
            reason = "",
            pageCount = layout.pages.size,
            pageWidth = layout.pageWidth,
            pageHeight = layout.pageHeight,
            marginLeft = 0,
            marginTop = 0,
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

    /** One laid-out text document: the geometry and the lines that fit on each page. */
    private data class TextLayout(
        val pageWidth: Int,
        val pageHeight: Int,
        val lineHeight: Int,
        val pages: List<List<String>>
    )

    private fun layoutText(text: String): TextLayout {
        val metrics = TextPageLayout.lineMetrics(
            pageHeight = PREVIEW_PAGE_HEIGHT_PT,
            marginTop = 0,
            marginBottom = 0,
            fontSpacing = TextPagePreview.textPaint().fontSpacing
        )
        val pages = TextPageSplitter.split(text, metrics.linesPerPage)
        return TextLayout(PREVIEW_PAGE_WIDTH_PT, PREVIEW_PAGE_HEIGHT_PT, metrics.lineHeight, pages)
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

        /** The paper the preview lays out for: A4 in points, the same fallback the write used with no attributes. */
        const val PREVIEW_PAGE_WIDTH_PT = 595
        const val PREVIEW_PAGE_HEIGHT_PT = 842
    }
}
