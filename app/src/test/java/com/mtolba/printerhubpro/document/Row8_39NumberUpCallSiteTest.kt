package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.printing.NumberUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Row 8.39's call site: a deck the person asked to put several slides on a sheet is laid out by the app, and the
 * job that goes out does not ask the printer to impose a second grid.
 *
 * The layout itself is proved in Row8_39SlidesPerSheetPrintTest, which drives composeDeck. This file proves the
 * three things between that layout and the wire, which nothing drove before:
 *  1. the count and the paper the job carries reach the conversion, instead of the deck always being converted
 *     one slide per page;
 *  2. one deck asked for two layouts is two documents - the memo is keyed by the layout as well as the bytes, so
 *     a 1-up answer is never served for a 4-up request;
 *  3. a pre-imposed job carries number-up 1, explicitly, and a job the app did not impose keeps whatever the
 *     person asked for (including nothing at all).
 *
 * What must turn each red:
 *  - dropping the perSheet/sheet pass-through in SlideDeckForPrint (1 reds: the converter sees 1 and null);
 *  - keying the memo on the bytes alone (2 reds: the second wire returns the 1-up bytes and calls stays at 1);
 *  - making NumberUp.forWire return pagesPerSheet, or null, when the app imposed the grid (3 reds on the first
 *    two cases) - null is the interesting one: absent means "printer default", which is not the same instruction
 *    as 1.
 *
 * What this does not do: the line in PrinterRepository that reassigns the payload to the value [NumberUp.forWire]
 * returns is Android code and is not executed here, and no test here draws a picture or a grid - that is the
 * renderer's own file. The converter is injected, so no PDF writer is needed.
 */
class Row8_39NumberUpCallSiteTest {

    private lateinit var outDir: File

    @Before
    fun setUp() {
        outDir = Files.createTempDirectory("row-8-39-call-site").toFile()
        SlideDeckForPrint.clear()
    }

    private fun deck(vararg parts: String): ByteArray = parts.joinToString("").toByteArray()

    private fun converted(pages: Int, contents: String): SlidePdfWriter.Result {
        val file = File(outDir, SlidePdfWriter.FILE_NAME)
        file.writeBytes(contents.toByteArray())
        return SlidePdfWriter.Result(true, file, pages, List(pages) { emptyList() }, "")
    }

    @Test
    fun `the count and the paper the job carries reach the conversion`() {
        val bytes = deck("PK", "handout")
        val a4 = SlidePaper.pointsFor(PaperSize.A4)
        assertNotNull(a4)

        var seenPerSheet = -1
        var seenSheet: SlidePdfWriter.Sheet? = null
        val wire = SlideDeckForPrint.wire(bytes, outDir, perSheet = 4, sheet = a4) { _, _, count, paper ->
            seenPerSheet = count
            seenSheet = paper
            converted(pages = 1, contents = "%PDF-1.7 four up")
        }

        assertNotNull(wire)
        assertEquals(4, seenPerSheet)
        assertEquals(595, seenSheet!!.widthPt)
        assertEquals(842, seenSheet!!.heightPt)
        // Four slides on one sheet is one page, not four.
        assertEquals(1, wire!!.pages)
    }

    @Test
    fun `one deck asked for two layouts is two documents, not one memo entry`() {
        val bytes = deck("PK", "same deck, two handouts")
        val a4 = SlidePaper.pointsFor(PaperSize.A4)
        var calls = 0

        val oneUp = SlideDeckForPrint.wire(bytes, outDir) { _, _, count, _ ->
            calls++
            converted(pages = 6, contents = "%PDF-1.7 six slides, count=$count")
        }
        val fourUp = SlideDeckForPrint.wire(bytes, outDir, perSheet = 4, sheet = a4) { _, _, count, _ ->
            calls++
            converted(pages = 2, contents = "%PDF-1.7 two sheets, count=$count")
        }

        // The second request is a different document, so it is converted rather than answered from the first.
        assertEquals(2, calls)
        assertEquals("application/pdf", fourUp!!.mime)
        assertEquals("%PDF-1.7 six slides, count=1", String(oneUp!!.bytes))
        assertEquals("%PDF-1.7 two sheets, count=4", String(fourUp.bytes))
        assertEquals(2, fourUp.pages)
    }

    @Test
    fun `a pre-imposed job says number-up 1 instead of leaving it to the printer`() {
        // The grid is already on the page: 1 is the instruction, and absent is not 1.
        assertEquals(1, NumberUp.forWire(4, preImposed = true)!!)
        assertEquals(1, NumberUp.forWire(null, preImposed = true)!!)
        assertEquals(1, NumberUp.forWire(9, preImposed = true)!!)
        // Nothing was imposed by the app, so the person's own request stands untouched - including silence.
        assertEquals(4, NumberUp.forWire(4, preImposed = false)!!)
        assertNull(NumberUp.forWire(null, preImposed = false))
    }

    @Test
    fun `a paper size this app has no measurement for is refused, not guessed`() {
        assertEquals(595, SlidePaper.pointsFor(PaperSize.A4)!!.widthPt)
        assertEquals(842, SlidePaper.pointsFor(PaperSize.A4)!!.heightPt)
        assertEquals(612, SlidePaper.pointsFor(PaperSize.LETTER)!!.widthPt)
        // UNKNOWN is the enum's "the printer decides"; drawing a grid on a guessed sheet is the guess this refuses.
        assertNull(SlidePaper.pointsFor(PaperSize.UNKNOWN))
    }
}
