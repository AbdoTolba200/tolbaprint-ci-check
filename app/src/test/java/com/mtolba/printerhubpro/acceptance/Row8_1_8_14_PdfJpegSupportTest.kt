package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.printing.SourceFormatPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Rows 8.1 (PDF file support must be real) and 8.14 (JPEG). Only the verdict the print pipeline
 * gives a PDF and a JPEG at intake is tested, using real file-signature bytes (%PDF-, FF D8 FF),
 * a wrong extension, and a wrong MIME. NOT covered: PdfRenderer page counting and bitmap decode,
 * which need a device. So both rows stay partial: intake is tested, rendering is not.
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row8_1_8_14_PdfJpegSupportTest {
    private val pdfHead = "%PDF-1.7\n".toByteArray()
    private val jpegHead = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

    @Test fun `a pdf is printable by name and mime`() {
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, SourceFormatPolicy.classify("a.pdf", "application/pdf", pdfHead).status)
    }

    @Test fun `a pdf is printable from its content when the name and mime say nothing`() {
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, SourceFormatPolicy.classify("download", "application/octet-stream", pdfHead).status)
    }

    @Test fun `jpg and jpeg are printable without conversion`() {
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, SourceFormatPolicy.classify("p.jpg", "image/jpeg", jpegHead).status)
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, SourceFormatPolicy.classify("p.jpeg", "image/jpeg", jpegHead).status)
    }
}
