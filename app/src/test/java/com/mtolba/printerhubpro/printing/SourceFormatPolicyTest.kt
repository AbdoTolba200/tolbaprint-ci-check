package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.1: the selection-time verdict never refuses a format. Every name below used to come back
 * UNSUPPORTED and stopped the print flow.
 */
class SourceFormatPolicyTest {

    private val formerlyRefused = listOf(
        "page.html", "data.csv", "book.epub", "scan.tif", "logo.svg",
        "old.doc", "old.xls", "old.ppt", "bundle.zip", "app.apk", "song.mp3", "firmware.bin"
    )

    @Test
    fun `no format is refused any more`() {
        formerlyRefused.forEach { name ->
            val verdict = SourceFormatPolicy.classify(name, "")
            assertNotEquals("$name was refused", SourceFormatPolicy.Status.UNSUPPORTED, verdict.status)
            assertTrue("$name has no label", verdict.label.isNotBlank())
        }
    }

    @Test
    fun `a printable format that loses formatting says so`() {
        formerlyRefused.forEach { name ->
            val verdict = SourceFormatPolicy.classify(name, "")
            assertTrue("$name has no honest note", verdict.note.isNotBlank())
        }
    }

    @Test
    fun `pdf and images keep their look and carry no warning`() {
        val pdf = SourceFormatPolicy.classify("report.pdf", "application/pdf")
        val image = SourceFormatPolicy.classify("photo.png", "image/png")
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, pdf.status)
        assertEquals("PDF", pdf.label)
        assertEquals("", pdf.note)
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, image.status)
        assertEquals("", image.note)
    }

    @Test
    fun `heic still needs the on-device conversion`() {
        val verdict = SourceFormatPolicy.classify("IMG_0042.heic", "image/heic")
        assertEquals(SourceFormatPolicy.Status.NEEDS_CONVERSION, verdict.status)
        assertEquals(SourceFormatPolicy.CONVERSION_NOTE, verdict.note)
    }

    @Test
    fun `a spreadsheet is printable as text with the sheet note`() {
        val verdict = SourceFormatPolicy.classify("marks.xlsx", "")
        assertEquals(SourceFormatPolicy.Status.PRINTABLE_TEXT_ONLY, verdict.status)
        assertTrue(verdict.note.contains("صفًا في سطر"))
    }

    @Test
    fun `an archive prints its listing and says the contents are not printed`() {
        val verdict = SourceFormatPolicy.classify("photos.zip", "application/zip")
        assertTrue(verdict.note.contains("قائمة أسماء الملفات"))
    }

    @Test
    fun `the signature decides when the name has no extension`() {
        val verdict = SourceFormatPolicy.classify("download", "application/octet-stream", "%PDF-1.7".toByteArray())
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, verdict.status)
        assertEquals("PDF", verdict.label)
    }

    @Test
    fun `the format is still named even though nothing is refused`() {
        assertTrue(SourceFormatPolicy.classify("marks.xlsx", "").label.contains("جدول"))
        assertTrue(SourceFormatPolicy.classify("old.doc", "").label.contains("Word"))
        assertTrue(SourceFormatPolicy.classify("logo.svg", "").label.contains("SVG"))
        assertTrue(SourceFormatPolicy.classify("scan.tif", "image/tiff").label.contains("TIFF"))
        val unknown = SourceFormatPolicy.classify("firmware.bin", "")
        assertTrue(unknown.label.isNotBlank())
        assertTrue(unknown.note.contains("غير معروف"))
    }

    @Test
    fun `extensionOf still returns the suffix the rest of the app expects`() {
        assertEquals("pdf", SourceFormatPolicy.extensionOf("Report.PDF"))
        assertEquals("", SourceFormatPolicy.extensionOf("no-extension"))
    }
}
