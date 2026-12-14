package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Row 50.39: the document is classified by its content, not by its name alone.
 *
 * The page's own note on the row: the widget test only proved the widget passes through the docKind the host
 * sent, and "the file name is not an input to anything under test", so the half of the sentence that says the
 * classification does not come from the name was unwitnessed. It is decided here, in the router the whole app
 * asks, so the witness belongs here rather than on a screen.
 *
 * What must turn these red:
 *  - reading the extension before the bytes: case 1 classifies a PNG named report.pdf, and case 2 a PDF named
 *    photo.png;
 *  - asking the MIME type instead of the bytes: case 1 and case 2 send a MIME type that agrees with the name,
 *    so a reader that trusted either would answer the name's kind;
 *  - guessing a container from its bytes: case 4 is the honest boundary - three names over one zip - and it
 *    asserts what the router does, so a change that starts claiming a zip is a deck without its name fails.
 *
 * What this does not do: it does not prove the SUGGESTION is built from this classification - that is row
 * 50.40's subject - and it does not read any screen.
 */
class Row50_39ContentNotNameTest {

    private fun bytes(vararg parts: String): ByteArray = parts.joinToString("").toByteArray(Charsets.ISO_8859_1)

    /** A zip container: the bytes a docx, xlsx or pptx all share. */
    private fun zipOf(entry: String = "content.xml"): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(entry))
            z.write("<x/>".toByteArray())
            z.closeEntry()
        }
        return out.toByteArray()
    }

    private val pngHead = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    )

    @Test
    fun `an image named report pdf is an image`() {
        val plan = DocumentTypeRouter.plan("report.pdf", "application/pdf", pngHead)
        assertEquals(DocumentTypeRouter.Kind.IMAGE, plan.kind)
    }

    @Test
    fun `a pdf named photo png is a pdf`() {
        val plan = DocumentTypeRouter.plan("photo.png", "image/png", bytes("%PDF-1.7"))
        assertEquals(DocumentTypeRouter.Kind.PDF, plan.kind)
    }

    @Test
    fun `the same bytes under two names keep their content's kind`() {
        val pdf = bytes("%PDF-1.4")
        assertEquals(DocumentTypeRouter.Kind.PDF, DocumentTypeRouter.plan("a.pdf", "", pdf).kind)
        assertEquals(DocumentTypeRouter.Kind.PDF, DocumentTypeRouter.plan("a.bin", "", pdf).kind)
        assertEquals(DocumentTypeRouter.Kind.PDF, DocumentTypeRouter.plan("no extension at all", "", pdf).kind)
    }

    @Test
    fun `text with no name to speak of is still text`() {
        val plan = DocumentTypeRouter.plan("blob", "", bytes("Dear Sir, the printer is on fire."))
        assertEquals(DocumentTypeRouter.Kind.TEXT, plan.kind)
    }

    /**
     * The name table decides a zip's kind: pptx/xlsx/docx map to the Office kinds, zip/rar/7z map to
     * ARCHIVE, and the signature cannot tell them apart because they are all zips. So a case like this one
     * must never be "fixed" by reading more of the bytes - there is nothing in them to read. If the name
     * table changes, this is the case that should red.
     */
    @Test
    fun `a zip is an office document only because of its name, and that is the honest boundary`() {
        val zip = zipOf()
        assertEquals(DocumentTypeRouter.Kind.SLIDES, DocumentTypeRouter.plan("deck.pptx", "", zip).kind)
        assertEquals(DocumentTypeRouter.Kind.SHEET, DocumentTypeRouter.plan("book.xlsx", "", zip).kind)
        assertEquals(DocumentTypeRouter.Kind.WORD, DocumentTypeRouter.plan("letter.docx", "", zip).kind)
        // The same bytes with no Office name are a container and nothing more: the router does not guess which
        // document is inside a zip, and saying "presentation" from the bytes alone would be that guess.
        assertEquals(DocumentTypeRouter.Kind.ARCHIVE, DocumentTypeRouter.plan("bundle.zip", "", zip).kind)
    }
}
