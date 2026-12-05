package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Row 32.2: the page analysis behind [DocumentFactsReader].
 *
 * The reader itself needs a device: it opens the file through PdfRenderer and renders pages. What it
 * then decides is pure, and that is what these tests run: which size each page is, and how many pages
 * are blank. The numbers below are the ones the reader puts on [DocumentFacts.pageSizes] and
 * [DocumentFacts.blankPages].
 *
 * Not covered here, and not claimed: a real PDF opened and rendered on a device. That part of the row
 * stays open until something renders a file.
 */
class Row32_2PageAnalysisTest {

    private val a4Portrait = 595 to 842
    private val a4Landscape = 842 to 595

    @Test fun `every page gets its own size and an unknown page keeps its place`() {
        val sizes = PageSizeList.of(listOf(a4Portrait, 100 to 100, a4Landscape))
        assertEquals(listOf("A4", UNKNOWN_PAGE_SIZE, "A4"), sizes)
    }

    @Test fun `a uniform document lists the size once per page, not once in total`() {
        val sizes = PageSizeList.of(listOf(a4Portrait, a4Portrait, a4Portrait))
        assertEquals(3, sizes.size)
        assertEquals(listOf("A4", "A4", "A4"), sizes)
    }

    @Test fun `a landscape page is the same paper as the portrait one`() {
        assertEquals(PageSizeList.of(listOf(a4Portrait)), PageSizeList.of(listOf(a4Landscape)))
    }

    @Test fun `blank pages are counted when every page was rendered`() {
        assertEquals(1, BlankPageCount.of(listOf(false, true, false), renderedPages = 3, totalPages = 3))
    }

    @Test fun `a document with no blank page says zero rather than unknown`() {
        assertEquals(0, BlankPageCount.of(listOf(false, false), renderedPages = 2, totalPages = 2))
    }

    @Test fun `one page that would not render makes the whole blank count unknown`() {
        assertNull(BlankPageCount.of(listOf(false, null, true), renderedPages = 3, totalPages = 3))
    }

    @Test fun `a document longer than the sampling cap has no blank count`() {
        assertNull(BlankPageCount.of(listOf(false, true), renderedPages = 2, totalPages = 5))
    }

    @Test fun `a document with no pages has no blank count`() {
        assertNull(BlankPageCount.of(emptyList(), renderedPages = 0, totalPages = 0))
    }

    @Test fun `sizes and blanks are read off the same three page document`() {
        // Page 1 A4 with ink, page 2 A4 blank, page 3 a size nothing recognises with ink.
        val sizes = PageSizeList.of(listOf(a4Portrait, a4Portrait, 300 to 300))
        val blanks = BlankPageCount.of(listOf(false, true, false), renderedPages = 3, totalPages = 3)
        assertEquals(listOf("A4", "A4", UNKNOWN_PAGE_SIZE), sizes)
        assertEquals(1, blanks)
        // The unknown page is still counted in the document: it was looked at, it just has no name.
        assertEquals(3, sizes.size)
    }
}
