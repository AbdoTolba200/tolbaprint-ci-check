package com.mtolba.printerhubpro.office

import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CancellationException

/**
 * The local conversion boundary, not a print-route decision. A future caller must first decide
 * whether the printer should receive the original file. Nothing here falls back to text or sends.
 */
internal object OfficePdfPreparation {
    const val PDF_MIME = "application/pdf"

    interface Renderer {
        fun docx(document: DocxDocument, output: File): Rendered
        fun xlsx(workbook: XlsxWorkbook, output: File): Rendered
    }

    data class Rendered(val pages: Int, val notes: List<String>)

    sealed class Result {
        object NotApplicable : Result()
        data class Refused(val code: String) : Result()

        /** A private cache file owned by the caller, which must delete it when sending is done. */
        data class Ready(val file: File, val pages: Int, val notes: List<String>) : Result() {
            val mime: String get() = PDF_MIME
        }
    }

    /** Pass an app-private cache directory. Only a completed renderer result can leave a file there. */
    fun prepare(name: String, bytes: ByteArray, cacheDir: File, renderer: Renderer): Result {
        val extension = name.trim().substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension != "docx" && extension != "xlsx") return Result.NotApplicable
        val render: (File) -> Rendered = if (extension == "docx") {
            when (val read = DocxReader.read(bytes)) {
                is DocxRead.Refused -> return Result.Refused(read.refusal.code)
                is DocxRead.Ok -> { output -> renderer.docx(read.document, output) }
            }
        } else {
            when (val read = XlsxReader.read(bytes)) {
                is XlsxRead.Refused -> return Result.Refused(read.refusal.code)
                is XlsxRead.Ok -> { output -> renderer.xlsx(read.workbook, output) }
            }
        }
        var staged: File? = null
        var ownsReadyFile = false
        try {
            if (!cacheDir.isDirectory && !cacheDir.mkdirs() && !cacheDir.isDirectory) {
                return Result.Refused("OFFICE_PDF_CACHE_UNAVAILABLE")
            }
            val file = File.createTempFile("office-prepared-", ".pdf", cacheDir)
            staged = file
            val rendered = render(file)
            // This checks renderer contract and basic shape only; it does not validate PDF structure.
            if (rendered.pages < 1 || !hasPdfHeader(file)) {
                return Result.Refused("OFFICE_PDF_NO_OUTPUT")
            }
            val ready = Result.Ready(file, rendered.pages, rendered.notes.distinct())
            ownsReadyFile = true
            return ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return Result.Refused("OFFICE_PDF_IO_FAILURE")
        } catch (_: RuntimeException) {
            return Result.Refused("OFFICE_PDF_RENDER_FAILED")
        } finally {
            if (!ownsReadyFile) staged?.delete()
        }
    }

    private fun hasPdfHeader(file: File): Boolean = file.inputStream().buffered().use { input ->
        "%PDF-".all { input.read() == it.code }
    }
}
