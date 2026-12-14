package com.mtolba.printerhubpro.office

import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.mtolba.printerhubpro.printing.OfficeConversionFailed
import com.mtolba.printerhubpro.printing.OfficePdfConversion
import java.io.File

/**
 * 8.25: the device implementation of [OfficePdfConversion], over the renderer the Office cut added.
 *
 * Written against the API names in the Office handoff, which is all I was given: the one line marked ADAPT is
 * the only place the real signature is needed. Everything else - the write, the read-back, the delete - is the
 * contract this patch depends on.
 *
 * The page count is read back from the produced file with PdfRenderer rather than taken from the renderer's own
 * report, because the number that travels to the printer and into the journal has to be the number of pages the
 * file actually has.
 */
class AndroidOfficePdfConversion : OfficePdfConversion {

    override fun convert(name: String, bytes: ByteArray, outputDir: File): OfficePdfConversion.Converted {
        outputDir.mkdirs()
        var produced: File? = null
        try {
            // ADAPT, resolved against the real cut: the entry point is OfficePdfPreparation.prepare,
            // which reads the bytes, picks docx or xlsx from the name, and returns
            // Ready(file, pages, notes) / Refused(code) / NotApplicable. The renderer it takes is
            // AndroidOfficePdfRenderer(typeface), an OfficePdfPreparation.Renderer. The file it
            // produces is the one this contract reads back and deletes.
            val prepared = OfficePdfPreparation.prepare(
                name = name,
                bytes = bytes,
                cacheDir = outputDir,
                renderer = AndroidOfficePdfRenderer(Typeface.DEFAULT)
            )
            val ready = when (prepared) {
                is OfficePdfPreparation.Result.Ready -> prepared
                is OfficePdfPreparation.Result.Refused ->
                    throw OfficeConversionFailed("the converter refused $name: ${prepared.code}")
                OfficePdfPreparation.Result.NotApplicable ->
                    throw OfficeConversionFailed("$name is not a format the converter handles")
            }
            produced = ready.file
            if (!ready.file.isFile || ready.file.length() == 0L) {
                throw OfficeConversionFailed("the renderer wrote no file for $name")
            }
            val head = ByteArray(5)
            ready.file.inputStream().use { it.read(head) }
            if (String(head, Charsets.US_ASCII) != "%PDF-") {
                throw OfficeConversionFailed("the produced file does not start with %PDF-")
            }
            // The authoritative count is the file's own, not the renderer's report: this is the number
            // that travels to the printer and into the journal.
            val pages = ParcelFileDescriptor.open(ready.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { it.pageCount }
            }
            if (pages <= 0) throw OfficeConversionFailed("the produced file has no pages")
            return OfficePdfConversion.Converted(bytes = ready.file.readBytes(), pages = pages)
        } catch (t: Throwable) {
            if (t is OfficeConversionFailed) throw t
            throw OfficeConversionFailed("conversion of $name failed: ${t.message}", t)
        } finally {
            // The contract: no cache file survives the call, on the success path and on every failure path.
            produced?.delete()
        }
    }

    companion object {
        /** One directory, so a leak shows up as a non-empty directory rather than as a hunt. */
        const val OUT_DIR = "office-converted"
    }
}
