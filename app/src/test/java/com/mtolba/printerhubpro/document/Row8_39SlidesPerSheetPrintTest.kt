package com.mtolba.printerhubpro.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Row 8.39: several slides on one sheet, laid out by the app on the paper the print job chose.
 *
 * This is the print-layout half. The model's own tests - the counts offered, the grid per count, the chunking, the
 * hidden-slide rule - already live in Row8DocumentTests.kt as class Row8_39SlidesPerSheetTest, and this file must not
 * carry that name: the first cut of this patch declared the class twice and neither copy compiled.
 *
 * Changing [SlidePdfWriter.Page] from one bitmap to a list of cells is a change to every existing use of Page, so every
 * file that mentions SlidePdfWriter was read for it: SlidePdfWriter.kt itself (rewritten); Row8_55SlidePdfTest.kt (four
 * `page.bitmap` reads and one recycle loop - all updated to `cells.single().bitmap`, which is the same bitmap drawn into
 * the same full-page rect); Row8OfficeReadNotesDrawnSlidesTest.kt (builds SlidePdfWriter.Result only, whose shape is
 * unchanged); Row8_55SlideConvertForPrintTest.kt (calls convertForPrint with its defaults, unchanged); OfficeReadNotes.kt
 * (takes SlidePdfWriter.Result, unchanged); androidTest/SlidePdfDeviceTest.kt (calls write(deck, out) with its defaults,
 * unchanged); and Row8DocumentTests.kt (mentions SlideSheetLayout, not Page).
 *
 * [SlideSheetLayout] held the whole model - the counts it offers, the grid per count and orientation, the chunking into
 * sheets - and nothing called it, while [SlidePdfWriter] printed one slide per page whatever the person asked for. This
 * file drives [SlidePdfWriter.composeDeck], which is the same function [SlidePdfWriter.compose] calls once the bytes are
 * a deck, so the assertions are about the real layout and not about a helper standing beside it.
 *
 * What must turn these red: routing 1-up through the grid (page 1's cell would stop filling the page); rounding an
 * offered count to the nearest one; a handout without paper; a slide stretched to fill its cell instead of kept at its
 * own proportions; or the grid read as a single column.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row8_39SlidesPerSheetPrintTest {

    private val widescreenWidth = 12_192_000
    private val widescreenHeight = 6_858_000

    private fun slide(number: Int) = SlidePage(
        number = number,
        partName = "slide$number.xml",
        hidden = false,
        widthEmu = widescreenWidth,
        heightEmu = widescreenHeight,
        shapes = emptyList(),
    )

    private fun deck(count: Int, width: Int = widescreenWidth, height: Int = widescreenHeight) = SlideGeometry.Deck(
        widthEmu = width,
        heightEmu = height,
        slides = (1..count).map { slide(it) },
    )

    private fun pages(composition: SlidePdfWriter.Composition): List<SlidePdfWriter.Page> =
        (composition as SlidePdfWriter.Composition.Pages).pages

    private fun refusal(composition: SlidePdfWriter.Composition): String =
        (composition as SlidePdfWriter.Composition.Refused).code

    private val a4 = SlidePdfWriter.Sheet(595, 842)

    @Test
    fun oneUpIsTheSlidePrintAndIsNotRoutedThroughTheGrid() {
        val result = pages(SlidePdfWriter.composeDeck(deck(3), perSheet = 1))
        assertEquals("one page per slide", 3, result.size)
        val first = result.first()
        assertEquals(960, first.widthPt)
        assertEquals(540, first.heightPt)
        assertEquals("one slide on the page", 1, first.cells.size)
        val cell = first.cells.single()
        assertEquals("the bitmap still fills the whole page", 0f, cell.left, 0.001f)
        assertEquals(0f, cell.top, 0.001f)
        assertEquals(960f, cell.right, 0.001f)
        assertEquals(540f, cell.bottom, 0.001f)
    }

    @Test
    fun fourPerSheetUsesTheTwoByTwoGridOnTheChosenPaper() {
        val result = pages(SlidePdfWriter.composeDeck(deck(7), perSheet = 4, sheet = a4))
        assertEquals("seven slides, four to a sheet", 2, result.size)
        assertEquals("a landscape deck gets a landscape sheet", 842, result.first().widthPt)
        assertEquals(595, result.first().heightPt)
        assertEquals(4, result[0].cells.size)
        assertEquals(3, result[1].cells.size)
        assertEquals(listOf(1, 2, 3, 4), result[0].cells.map { it.slideNumber })
        assertEquals(listOf(5, 6, 7), result[1].cells.map { it.slideNumber })
        assertEquals("page numbers are 1..n", listOf(1, 2), result.map { it.number })
    }

    @Test
    fun theGridIsReadAcrossAndDownNotAsOneColumn() {
        val first = pages(SlidePdfWriter.composeDeck(deck(4), perSheet = 4, sheet = a4)).first()
        val topLeft = first.cells[0]
        val topRight = first.cells[1]
        val bottomLeft = first.cells[2]
        val bottomRight = first.cells[3]
        assertTrue("cell 2 is to the right of cell 1", topRight.left > topLeft.left)
        assertEquals("and on the same row", topLeft.top, topRight.top, 0.001f)
        assertTrue("cell 3 is below cell 1", bottomLeft.top > topLeft.top)
        assertEquals("and in the same column", topLeft.left, bottomLeft.left, 0.001f)
        assertTrue("cell 4 is the far corner", bottomRight.left > bottomLeft.left && bottomRight.top > topRight.top)
    }

    @Test
    fun everySlideKeepsItsOwnProportionsInsideItsCell() {
        val first = pages(SlidePdfWriter.composeDeck(deck(4), perSheet = 4, sheet = a4)).first()
        for (cell in first.cells) {
            val drawn = (cell.right - cell.left) / (cell.bottom - cell.top)
            assertEquals("a 16:9 slide is drawn 16:9, never stretched", 16f / 9f, drawn, 0.02f)
            assertTrue("inside the page", cell.left >= 0f && cell.top >= 0f)
            assertTrue(cell.right <= first.widthPt + 0.001f)
            assertTrue(cell.bottom <= first.heightPt + 0.001f)
        }
    }

    @Test
    fun sixPerSheetUsesTheThreeByTwoGrid() {
        val result = pages(SlidePdfWriter.composeDeck(deck(7), perSheet = 6, sheet = a4))
        assertEquals(2, result.size)
        assertEquals(6, result[0].cells.size)
        assertEquals(1, result[1].cells.size)
        val first = result[0]
        assertTrue("slide 4 starts a new row", first.cells[3].top > first.cells[0].top)
        assertEquals("and returns to the first column", first.cells[0].left, first.cells[3].left, 0.001f)
    }

    @Test
    fun ninePerSheetIsTheThreeByThreeGrid() {
        val result = pages(SlidePdfWriter.composeDeck(deck(10), perSheet = 9, sheet = a4))
        assertEquals(2, result.size)
        assertEquals(9, result[0].cells.size)
        assertEquals(1, result[1].cells.size)
    }

    @Test
    fun aPortraitDeckKeepsThePaperUpright() {
        val portrait = deck(2, width = widescreenHeight, height = widescreenWidth)
        val first = pages(SlidePdfWriter.composeDeck(portrait, perSheet = 2, sheet = a4)).first()
        assertEquals("portrait paper stays portrait", 595, first.widthPt)
        assertEquals(842, first.heightPt)
        assertTrue("two on an upright sheet stack", first.cells[1].top > first.cells[0].top)
        assertEquals(first.cells[0].left, first.cells[1].left, 0.001f)
    }

    @Test
    fun aCountTheLayoutDoesNotOfferIsRefusedRatherThanRounded() {
        assertEquals("PER_SHEET_NOT_OFFERED", refusal(SlidePdfWriter.composeDeck(deck(6), perSheet = 3, sheet = a4)))
        assertEquals("PER_SHEET_NOT_OFFERED", refusal(SlidePdfWriter.composeDeck(deck(6), perSheet = 0, sheet = a4)))
        assertEquals("PER_SHEET_NOT_OFFERED", refusal(SlidePdfWriter.composeDeck(deck(6), perSheet = 8, sheet = a4)))
    }

    @Test
    fun aHandoutWithNoPaperIsRefusedInsteadOfInventingOne() {
        assertEquals("SHEET_REQUIRED", refusal(SlidePdfWriter.composeDeck(deck(4), perSheet = 4, sheet = null)))
    }

    @Test
    fun aSheetWithNoAreaIsRefused() {
        assertEquals(
            "SHEET_INVALID",
            refusal(SlidePdfWriter.composeDeck(deck(4), perSheet = 4, sheet = SlidePdfWriter.Sheet(0, 0))),
        )
    }
}
