package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Row 8.53: the reason of an extractor refusal is a code and parameters, not a sentence.
 *
 * The row's sentence: every refusal from the extractor carries a code and its parameters rather than a
 * sentence, so all of the refusal's wording belongs to the screen. Before this, OfficePrintPlan built
 * NO_TEXT_IN_<EXT> with one parameter (the extension) and a `message` that spliced the extractor's own
 * Arabic sentence - sometimes with a caught exception's text inside it - into the middle. A screen in
 * English could not translate the middle of that sentence, which is the defect the row names.
 *
 * These tests drive [OfficePrintPlan.prepare], the entry point the send path and the screens both use, so
 * what is asserted is the payload a screen actually receives. The mutation that must turn the first test
 * red: dropping the "why" parameter (noteParams = mapOf("ext" to ...) alone), which is the state before
 * this row.
 *
 * WHY A CODE AND NOT A SHORTER SENTENCE: a code can be worded in the reader's language by a table that
 * can be read and tested (flutter_ui/lib/src/models/office_note_text.dart), and it cannot smuggle an
 * exception's message across. That is why the tests below assert the shape of the code as well as its
 * value: an identifier, no spaces, no Arabic.
 */
class Row8_53ExtractorRefusalCodesTest {

    private fun zip(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, body) ->
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** The plan a screen is handed for this file: an Office file the printer did not advertise. */
    private fun plan(name: String, bytes: ByteArray): OfficePrintPlan.Plan =
        OfficePrintPlan.prepare(
            name = name,
            bytes = bytes,
            protocol = PrinterProtocol.IPP,
            isNetwork = true,
            advertised = emptyList(),
            policy = OfficePrintPlan.FallbackPolicy.ASK,
            textApproved = true
        )

    private fun refusal(name: String, bytes: ByteArray): OfficePrintPlan.Plan.Refused {
        val p = plan(name, bytes)
        assertTrue("expected a refusal for $name, got $p", p is OfficePrintPlan.Plan.Refused)
        return p as OfficePrintPlan.Plan.Refused
    }

    private val identifier = Regex("^[A-Z][A-Z0-9_]*$")

    @Test
    fun row8_53TheReasonTravelsAsACodeBesideTheFileType() {
        // A DOCX container that opens and holds no word/document.xml: the extractor knows exactly why it
        // failed, and that "why" is what has to cross.
        val r = refusal("letter.docx", zip(mapOf("other.xml" to "<x/>")))
        assertEquals("NO_TEXT_IN_DOCX", r.reason)
        assertEquals("OFFICE_NOTE_NO_TEXT", r.noteKey)
        assertEquals("DOCX", r.noteParams["ext"])
        assertEquals(ExtractFailureCodes.DOCX_NO_DOCUMENT_XML, r.noteParams["why"])
        val why = r.noteParams.getValue("why")
        assertTrue("the reason must be an identifier, not a sentence: $why", identifier.matches(why))
        assertFalse("the reason must not carry Arabic: $why", why.any { it in '\u0600'..'\u06FF' })
        assertFalse("the reason must not carry spaces: $why", why.contains(' '))
    }

    @Test
    fun row8_53AnEmptyFileSaysEmptyFile() {
        val r = refusal("letter.docx", ByteArray(0))
        assertEquals(ExtractFailureCodes.EMPTY_FILE, r.noteParams["why"])
        assertEquals("DOCX", r.noteParams["ext"])
    }

    @Test
    fun row8_53ASheetWithNoCellTextSaysSo() {
        val r = refusal("book.xlsx", zip(mapOf("xl/workbook.xml" to "<workbook/>")))
        assertEquals("NO_TEXT_IN_XLSX", r.reason)
        assertEquals("XLSX", r.noteParams["ext"])
        assertEquals(ExtractFailureCodes.SHEET_NO_TEXT, r.noteParams["why"])
    }

    @Test
    fun row8_53TheCodesAreIdentifiersAndThereIsOneForEveryFailure() {
        assertTrue("a failure with no code is a failure a screen cannot word", ExtractFailureCodes.all.size >= 15)
        ExtractFailureCodes.all.forEach { code ->
            assertTrue("not an identifier: $code", identifier.matches(code))
            assertFalse("Arabic in a code: $code", code.any { it in '\u0600'..'\u06FF' })
        }
        // The set is what a test reads to know a new failure needs a sentence: a constant that is not in it
        // would be a code the screen never learns.
        listOf(
            ExtractFailureCodes.EMPTY_FILE,
            ExtractFailureCodes.DOCX_CONTAINER_UNREADABLE,
            ExtractFailureCodes.DOCX_NO_DOCUMENT_XML,
            ExtractFailureCodes.DOCX_BODY_UNREADABLE,
            ExtractFailureCodes.DOCX_NO_PRINTABLE_TEXT,
            ExtractFailureCodes.WORD_TEXT_UNREADABLE,
            ExtractFailureCodes.SHEET_NO_TEXT,
            ExtractFailureCodes.SLIDES_NO_TEXT,
            ExtractFailureCodes.OPENDOCUMENT_NO_TEXT,
            ExtractFailureCodes.EPUB_NO_TEXT,
            ExtractFailureCodes.RTF_NO_TEXT,
            ExtractFailureCodes.PAGE_NO_TEXT,
            ExtractFailureCodes.SVG_NO_TEXT,
            ExtractFailureCodes.ARCHIVE_EMPTY,
            ExtractFailureCodes.NO_PRINTABLE_TEXT
        ).forEach { assertTrue("$it is not in ExtractFailureCodes.all", it in ExtractFailureCodes.all) }
    }

    @Test
    fun row8_53AControlFileWithTextIsNotRefused() {
        // The control: the same entry point, a document that does have text. If the codes fired on a good
        // file the tests above would pass for the wrong reason.
        val bytes = zip(
            mapOf(
                "word/document.xml" to
                    "<w:document><w:body><w:p><w:r><w:t>Hello from the document</w:t></w:r></w:p></w:body></w:document>"
            )
        )
        val p = plan("letter.docx", bytes)
        assertTrue("a document with text must not be refused, got $p", p is OfficePrintPlan.Plan.Text)
        assertEquals("Hello from the document", (p as OfficePrintPlan.Plan.Text).text.trim())
    }
}
