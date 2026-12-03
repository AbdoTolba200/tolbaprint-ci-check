package com.mtolba.printerhubpro.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun zip(vararg parts: Pair<String, String>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { z ->
        for ((n, c) in parts) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
    }
    return out.toByteArray()
}

private fun pptx(): ByteArray = zip(
    "ppt/presentation.xml" to """<p:presentation><p:sldIdLst><p:sldId id="256" r:id="rId2"/><p:sldId id="257" r:id="rId1"/></p:sldIdLst></p:presentation>""",
    "ppt/_rels/presentation.xml.rels" to """<Relationships><Relationship Id="rId1" Type="x" Target="slides/slide1.xml"/><Relationship Id="rId2" Type="x" Target="slides/slide2.xml"/></Relationships>""",
    "ppt/slides/slide1.xml" to """<p:sld xmlns:p="x" show="0"><a:t>Hidden one</a:t></p:sld>""",
    "ppt/slides/slide2.xml" to """<p:sld xmlns:p="x"><a:t>مرحبا</a:t></p:sld>"""
)

class Row8_37SlidePreviewTest {
    @Test
    fun slidesComeInPresentationOrderNotFileOrderAndHiddenIsFlagged() {
        val deck = (PptxSlideReader.read(pptx()) as PptxRead.Deck).slides
        assertEquals(listOf("ppt/slides/slide2.xml", "ppt/slides/slide1.xml"), deck.map { it.partName })
        assertEquals(listOf(1, 2), deck.map { it.number })
        assertEquals(listOf(false, true), deck.map { it.hidden })
        assertEquals("مرحبا", deck[0].firstText)
    }

    @Test
    fun brokenFilesFailWithAReasonAndNeverThrow() {
        assertEquals(PptxRead.Failed("NOT_A_ZIP"), PptxSlideReader.read(byteArrayOf(1, 2, 3)))
        assertTrue(PptxSlideReader.read(zip("x.txt" to "y")) is PptxRead.Failed)
    }
}

class Row8_39SlidesPerSheetTest {
    @Test
    fun slidesAreGroupedPerSheetInOrder() {
        assertEquals(listOf(listOf(1, 2, 3, 4), listOf(5, 6)), SlideSheetLayout.sheets(listOf(1, 2, 3, 4, 5, 6), 4))
    }

    @Test
    fun anUnofferedCountReturnsNullNotAGuess() {
        assertNull(SlideSheetLayout.sheets(listOf(1, 2, 3), 5))
        assertNull(SlideSheetLayout.grid(7, true))
        assertEquals(SlideSheetLayout.Grid(3, 2), SlideSheetLayout.grid(6, true))
    }

    @Test
    fun hiddenSlidesAreLeftOutUnlessAskedFor() {
        val deck = (PptxSlideReader.read(pptx()) as PptxRead.Deck).slides
        assertEquals(listOf(1), SlideSheetLayout.selection(deck, null, false))
        assertEquals(listOf(1, 2), SlideSheetLayout.selection(deck, null, true))
        assertEquals(listOf(2), SlideSheetLayout.selection(deck, setOf(2), true))
    }
}

class Row8_25FontPreservationTest {
    private fun docx() = zip(
        "word/document.xml" to """<w:document><w:r><w:rPr><w:rFonts w:ascii="Calibri" w:cs="Amiri"/></w:rPr></w:r></w:document>""",
        "word/fontTable.xml" to """<w:fonts><w:font w:name="Amiri"><w:embedRegular r:id="rId1"/></w:font></w:fonts>"""
    )

    @Test
    fun usedAndEmbeddedFontsAreListed() {
        val r = (DocxFontReport.read(docx(), setOf("Calibri")) as DocxFonts.Ok).report
        assertEquals(setOf("Calibri", "Amiri"), r.used)
        assertEquals(setOf("Amiri"), r.embedded)
        assertTrue(r.preservable)
    }

    @Test
    fun aFontThatIsNeitherEmbeddedNorKnownAvailableIsNotPreservable() {
        val r = (DocxFontReport.read(docx(), emptySet()) as DocxFonts.Ok).report
        assertEquals(setOf("Calibri"), r.unavailable)
        assertFalse(r.preservable)
    }

    @Test
    fun whenAvailabilityIsNotSuppliedNothingIsClaimedPreserved() {
        val r = (DocxFontReport.read(docx(), null) as DocxFonts.Ok).report
        assertFalse(r.preservable)
    }

    @Test
    fun notADocxFails() {
        assertTrue(DocxFontReport.read(byteArrayOf(9, 9, 9, 9)) is DocxFonts.Failed)
    }
}

class Row8_30ConversionOrLayoutPathTest {
    @Test
    fun layoutIsKeptOnlyWhenAConverterActuallySucceeded() {
        assertEquals(OfficePath.ConvertedToPdf, OfficePrintPath.choose(OfficeKind.DOCX, true, true))
        assertEquals(OfficePath.Refused("CONVERSION_NOT_RUN"), OfficePrintPath.choose(OfficeKind.DOCX, true, null))
    }

    @Test
    fun withoutAConverterWordIsTextOnlyAndTheRestAreRefused() {
        assertEquals(OfficePath.TextOnly(OfficeKind.DOCX), OfficePrintPath.choose(OfficeKind.DOCX, false, null))
        assertEquals(OfficePath.Refused("NO_CONVERTER_FOR_PPTX"), OfficePrintPath.choose(OfficeKind.PPTX, false, null))
    }
}
