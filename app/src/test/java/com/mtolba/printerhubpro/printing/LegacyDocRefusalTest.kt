package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 8.31/8.32: one answer for a legacy .doc, from the two objects that used to disagree about it.
 *
 * OfficePrintPlan.route refused a .doc ("NO_EXTRACTOR_FOR_DOC") while DocumentTextExtractor.extractWord
 * printed "the readable runs" of the same file and called them text. The evidence went to the refusal:
 * the byte-level reader maps each byte to one char, so text Word stored as UTF-16LE - which is what it
 * does for any non-Latin document, including this user's Arabic ones - is invisible, because every
 * other byte is 0x00; and on a Latin document it returns the body plus the file's own structures. The
 * first test is the witness: with the readable-runs branch in place it printed "Quarterly sales report"
 * and the author and template strings and returned ok=true, so it goes red if that branch comes back.
 *
 * Written, not compiled, not run.
 */
@RunWith(RobolectricTestRunner::class)
class LegacyDocRefusalTest {

    /** A Word 97 file: OLE header, directory names, FIB, then the body in the charset Word chose. */
    private fun legacyDoc(body: String, charset: Charset): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE1.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()))
        out.write(ByteArray(504))
        listOf("Root Entry", "WordDocument", "1Table", "Data").forEach { name ->
            out.write(name.toByteArray(Charsets.UTF_16LE))
            out.write(byteArrayOf(0, 0))
        }
        out.write(byteArrayOf(0xEC.toByte(), 0xA5.toByte(), 0xC1.toByte(), 0x00, 0x0E, 0x00, 0x00, 0x00, 0x00, 0x10, 0x00, 0x00, 0x1C, 0x00, 0x00, 0x00))
        out.write(body.toByteArray(charset))
        out.write(ByteArray(32))
        out.write("Microsoft Office Word".toByteArray(charset))
        out.write(byteArrayOf(0, 0))
        out.write("Default Paragraph Font".toByteArray(charset))
        return out.toByteArray()
    }

    @Test
    fun `a latin legacy doc is refused instead of printing its binary runs`() {
        // 8.56: the reader names the format it was handed, so a caller that knows the file's name passes
        // it. Without it the refusal says "a Word document" - true, but not which one this was.
        val result = DocumentTextExtractor.extract(
            DocumentTypeRouter.Kind.WORD,
            legacyDoc("Quarterly sales report\r\nItem\tTotal\r\nPaper\t42\r\n", Charsets.ISO_8859_1),
            "letter.doc"
        )
        assertFalse("a legacy .doc must not claim text it cannot read", result.ok)
        assertEquals("", result.text)
        assertTrue("the reason must name the format, was: ${result.reason}", result.reason.contains("DOC"))
    }

    @Test
    fun `an arabic legacy doc reads as nothing rather than mojibake`() {
        val result = DocumentTextExtractor.extract(
            DocumentTypeRouter.Kind.WORD,
            legacyDoc("تقرير المبيعات الشهري لشهر نوفمبر", Charsets.UTF_16LE),
            "letter.doc"
        )
        assertFalse(result.ok)
        assertEquals("", result.text)
    }

    @Test
    fun `the send plan and the extractor give the same answer for a doc`() {
        val bytes = legacyDoc("Quarterly sales report", Charsets.ISO_8859_1)
        val route = OfficePrintPlan.route("letter.doc", PrinterProtocol.IPP, true, emptyList())
        assertTrue(route is OfficePrintPlan.Route.Refused)
        assertEquals("NO_EXTRACTOR_FOR_DOC", (route as OfficePrintPlan.Route.Refused).reason)
        assertFalse(DocumentTextExtractor.extract(DocumentTypeRouter.Kind.WORD, bytes, "letter.doc").ok)
        // The format is not refused: a printer that advertises application/msword still gets the bytes.
        assertTrue(
            OfficePrintPlan.route("letter.doc", PrinterProtocol.IPP, true, listOf("application/msword"))
                is OfficePrintPlan.Route.Native
        )
    }

    @Test
    fun `a docx still prints as text`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write("<w:document><w:body><w:p><w:r><w:t>Hello letter</w:t></w:r></w:p></w:body></w:document>".toByteArray())
            z.closeEntry()
        }
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.WORD, out.toByteArray())
        assertTrue(result.ok)
        assertTrue(result.text.contains("Hello letter"))
    }
}
