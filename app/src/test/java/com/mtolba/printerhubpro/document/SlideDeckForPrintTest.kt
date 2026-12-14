package com.mtolba.printerhubpro.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Row 8.55's caller: a slide deck becomes the document that goes to print_job.
 *
 * 8.55 built the writer and nothing called it, so a PowerPoint still went out as text. This file drives the seam
 * the send path uses - [SlideDeckForPrint] - rather than the writer: what a deck becomes on the wire, what
 * happens when it cannot be drawn, and that the sentence and the wire read one conversion and not two.
 *
 * The converter is injected, so these cases need no PDF writer and no device. The line that hands
 * [SlideDeckForPrint.Wire.bytes] to sendFileByProtocol is Android code and is not executed here; that gap is
 * named in the patch header rather than papered over.
 */
class SlideDeckForPrintTest {

    private lateinit var outDir: File

    @Before
    fun setUp() {
        outDir = Files.createTempDirectory("slide-deck-for-print").toFile()
        SlideDeckForPrint.clear()
    }

    private fun deck(vararg parts: String): ByteArray = parts.joinToString("").toByteArray()

    /** A conversion that wrote [pages] pages: the bytes are what the writer put on disk. */
    private fun converted(pages: Int, contents: String = "%PDF-1.7 deck"): SlidePdfWriter.Result {
        val file = File(outDir, SlidePdfWriter.FILE_NAME)
        file.writeBytes(contents.toByteArray())
        return SlidePdfWriter.Result(true, file, pages, List(pages) { emptyList() }, "")
    }

    @Test
    fun `a deck that converts goes on the wire as a pdf, one page per slide`() {
        val bytes = deck("PK", "deck")
        val wire = SlideDeckForPrint.wire(bytes, outDir) { _, _, _, _ -> converted(pages = 3, contents = "%PDF-1.7 three slides") }

        assertNotNull(wire)
        // The document print_job receives is the converted file, byte for byte - not the deck, and not its text.
        assertEquals("%PDF-1.7 three slides", String(wire!!.bytes))
        assertEquals("application/pdf", wire.mime)
        assertEquals(3, wire.pages)
    }

    @Test
    fun `a deck that does not convert leaves the text route standing, and says why`() {
        val refused = SlidePdfWriter.Result(false, null, 0, emptyList(), "SLIDE_PARSE_FAILED")
        val wire = SlideDeckForPrint.wire(deck("not a deck"), outDir) { _, _, _, _ -> refused }

        // Null is the answer, not a failure to try: the caller keeps the route it already had.
        assertNull(wire)
        // And the refusal is kept for the sentence, so the note can say the deck could not be drawn.
        val result = SlideDeckForPrint.result(deck("not a deck"), outDir) { _, _, _, _ -> refused }
        assertEquals("SLIDE_PARSE_FAILED", result!!.code)
        assertFalse(result.ok)
    }

    @Test
    fun `the conversion is asked for once and both callers read the same answer`() {
        val bytes = deck("PK", "same deck")
        var calls = 0
        val convert: (ByteArray, File, Int, SlidePdfWriter.Sheet?) -> SlidePdfWriter.Result = { _, _, _, _ ->
            calls++
            converted(pages = 2, contents = "%PDF-1.7 once")
        }

        // The facts reader asks first, then the send path: one conversion, not two.
        val forNotes = SlideDeckForPrint.result(bytes, outDir, convert = convert)
        val forWire = SlideDeckForPrint.wire(bytes, outDir, convert = convert)

        assertEquals(1, calls)
        assertTrue(forNotes!!.ok)
        assertEquals("%PDF-1.7 once", String(forWire!!.bytes))
        assertEquals(2, forWire.pages)
    }

    @Test
    fun `only a deck is a deck`() {
        // The send path asks this before it converts anything, so a document that is not a deck keeps the
        // bytes it had, byte for byte.
        assertTrue(SlideDeckForPrint.isDeck("deck.pptx"))
        assertTrue(SlideDeckForPrint.isDeck("deck.pptm"))
        assertTrue(SlideDeckForPrint.isDeck("deck.potx"))
        assertTrue(SlideDeckForPrint.isDeck("deck.ppt"))
        assertFalse(SlideDeckForPrint.isDeck("letter.docx"))
        assertFalse(SlideDeckForPrint.isDeck("sheet.xlsx"))
        assertFalse(SlideDeckForPrint.isDeck("document.pdf"))
        assertFalse(SlideDeckForPrint.isDeck("photo.png"))
        assertFalse(SlideDeckForPrint.isDeck("notes.txt"))
    }
}
