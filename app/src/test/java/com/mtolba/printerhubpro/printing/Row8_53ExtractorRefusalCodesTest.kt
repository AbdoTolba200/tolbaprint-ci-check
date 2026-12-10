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
            ExtractFailureCodes.NO_PRINTABLE_TEXT,
            ExtractFailureCodes.PDF_TEXT_UNAVAILABLE,
            ExtractFailureCodes.IMAGE_TEXT_UNAVAILABLE,
            // 50.85's ninth site: the adapter's own two failures, which used to be Arabic sentences only.
            ExtractFailureCodes.SOURCE_UNREADABLE,
            ExtractFailureCodes.SOURCE_TOO_LARGE_FOR_TEXT
        ).forEach { assertTrue("$it is not in ExtractFailureCodes.all", it in ExtractFailureCodes.all) }
    }

    @Test
    fun row8_53AWorkbookWithNoSheetsRefusesAndPrintsNothing() {
        // The defect this row was opened for: the zip opens, holds no xl/worksheets/ entry, and the reader
        // used to scrape the archive's own entry names out of the bytes and return them as the document.
        // A person printing that workbook got a page saying "xl/workbook.xml" and a run of PK markers.
        val r = refusal("book.xlsx", zip(mapOf("xl/workbook.xml" to "<workbook/>")))
        assertEquals("NO_TEXT_IN_XLSX", r.reason)
        assertEquals("XLSX", r.noteParams["ext"])
        assertEquals(ExtractFailureCodes.SHEET_NO_TEXT, r.noteParams["why"])
        assertFalse("the entry names must not reach the page: ${r.message}", r.message.contains("xl/workbook.xml"))
        assertFalse("nor the archive's own markers: ${r.message}", r.message.contains("PK"))
    }

    @Test
    fun row8_53AContainerThatIsNotAZipRefusesInsteadOfScrapingItsBytes() {
        // The other half of the same fallback: bytes that are not a zip at all used to be scraped for
        // printable runs, so a corrupt or renamed .xlsx printed whatever Latin text was inside the bytes.
        val notAZip = "this is not a workbook, it is a sentence in a file named like one".toByteArray()
        val r = refusal("book.xlsx", notAZip)
        assertEquals(ExtractFailureCodes.SHEET_NO_TEXT, r.noteParams["why"])
        assertFalse(
            "the scraped bytes must not reach the page: ${r.message}",
            r.message.contains("this is not a workbook")
        )
    }

    @Test
    fun row8_53TheSameRuleHoldsForDecksAndOpenDocuments() {
        // The deck, OpenDocument and EPUB readers carried the same fallback, so the fix is checked on
        // them too rather than on the one reader the defect was found in.
        val deck = refusal("deck.pptx", zip(mapOf("ppt/presentation.xml" to "<p/>")))
        assertEquals("NO_TEXT_IN_PPTX", deck.reason)
        assertEquals(ExtractFailureCodes.SLIDES_NO_TEXT, deck.noteParams["why"])

        val doc = refusal("doc.odt", zip(mapOf("mimetype" to "application/vnd.oasis.opendocument.text")))
        assertEquals(ExtractFailureCodes.OPENDOCUMENT_NO_TEXT, doc.noteParams["why"])

        // EPUB is not an Office extension this plan routes, so the reader is driven directly.
        val book = DocumentTextExtractor.extract(
            DocumentTypeRouter.Kind.EPUB,
            zip(mapOf("META-INF/container.xml" to "<container/>"))
        )
        assertFalse("a book with no chapters must not print scraped bytes", book.ok)
        assertEquals(ExtractFailureCodes.EPUB_NO_TEXT, book.reasonCode)
    }

    @Test
    fun row8_53APdfRefusesInsteadOfPrintingItsOwnSyntax() {
        // The same fallback on a class of ordinary files. A PDF's bytes are its syntax: objects, streams,
        // and text operators like "BT /F1 12 Tf (the page says hello) Tj ET". Scraped as readable runs,
        // that came out as the document, and the branch attached no note at all, so a person printing a
        // PDF got "/Type /Catalog" on a page that looked successful.
        val pdf = (
            "%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n" +
                "4 0 obj\n<< /Length 44 >>\nstream\nBT /F1 12 Tf (the page says hello) Tj ET\nendstream\nendobj\n" +
                "trailer\n<< /Root 1 0 R >>\nstartxref\n0\n%%EOF\n"
            ).toByteArray()
        val r = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.PDF, pdf)
        assertFalse("a PDF must not claim text by scraping its own bytes: ${r.text}", r.ok)
        assertEquals(ExtractFailureCodes.PDF_TEXT_UNAVAILABLE, r.reasonCode)
        assertTrue("nothing may print", r.text.isEmpty())
        assertTrue("the refusal still says why, for a log", r.reason.isNotBlank())
    }

    @Test
    fun row8_53APictureRefusesInsteadOfPrintingItsHeaderAndMetadata() {
        // A JPEG with its JFIF header and a camera string, which is what a photo's readable runs are.
        val jpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10,
            0x4A, 0x46, 0x49, 0x46, 0x00, 0x01
        ) + "Canon EOS 90D 2024:07:14 18:22:01".toByteArray()
        listOf(
            DocumentTypeRouter.Kind.IMAGE,
            DocumentTypeRouter.Kind.HEIC_IMAGE,
            DocumentTypeRouter.Kind.TIFF_IMAGE
        ).forEach { kind ->
            val r = DocumentTextExtractor.extract(kind, jpeg)
            assertFalse("$kind must not print its own bytes: ${r.text}", r.ok)
            assertEquals(ExtractFailureCodes.IMAGE_TEXT_UNAVAILABLE, r.reasonCode)
            assertTrue("nothing may print for $kind", r.text.isEmpty())
            assertTrue("$kind still says why, for a log", r.reason.isNotBlank())
        }
    }

    @Test
    fun row8_53AnUnrecognisedFileStillPrintsItsReadableRunsAndSaysSo() {
        // The deliberate difference, asserted so a later sweep cannot quietly make the two branches the
        // same. An unknown file has no format to read, and the note tells the person that what prints is
        // the readable parts of its bytes; a PDF or a picture HAS a format, and the format says there is
        // no text to print, which is why those refuse instead of printing something plausible.
        val r = DocumentTextExtractor.extract(
            DocumentTypeRouter.Kind.UNKNOWN,
            "some bytes that are not any known format".toByteArray()
        )
        assertTrue("an unknown file's readable runs are the documented behaviour: ${r.reason}", r.ok)
        assertTrue("the note must say what printed", r.note.isNotBlank())
        assertTrue("and the runs must be the bytes, not an invented sentence: ${r.text}", r.text.contains("some bytes"))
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
