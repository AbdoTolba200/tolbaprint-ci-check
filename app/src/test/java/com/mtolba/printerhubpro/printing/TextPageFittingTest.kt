package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.21. 770 pt of text per A4 page, so 55 lines at 12 pt, 60 at 11 pt, 111 at 6 pt; every
 * expectation below is derived from those three facts and the arithmetic of dividing lines by pages.
 */
class TextPageFittingTest {

    @Test
    fun `text that already fits keeps its type size and says nothing`() {
        val fitted = TextPageFitting.fitToPages(totalLines = 20, targetPages = 3, base = TextPageMetrics())
        assertEquals(12, fitted.metrics.fontPt)
        assertEquals(1, fitted.pages)
        assertTrue(fitted.fits)
        assertEquals("", fitted.note)
    }

    @Test
    fun `200 lines fit in 2 pages at 6 point`() {
        val fitted = TextPageFitting.fitToPages(totalLines = 200, targetPages = 2, base = TextPageMetrics())
        assertEquals(6, fitted.metrics.fontPt)
        assertEquals(2, fitted.pages)
        assertTrue(fitted.fits)
        assertTrue(fitted.note.contains("6"))
    }

    @Test
    fun `60 lines fit one page at 11 point`() {
        val fitted = TextPageFitting.fitToPages(totalLines = 60, targetPages = 1, base = TextPageMetrics())
        assertEquals(11, fitted.metrics.fontPt)
        assertEquals(1, fitted.pages)
        assertTrue(fitted.fits)
    }

    @Test
    fun `a thousand lines do not fit one page and the real page count is given`() {
        val fitted = TextPageFitting.fitToPages(totalLines = 1000, targetPages = 1, base = TextPageMetrics())
        assertEquals(6, fitted.metrics.fontPt)
        assertEquals(10, fitted.pages)
        assertFalse(fitted.fits)
        assertTrue(fitted.note.isNotEmpty())
    }

    @Test
    fun `a target of zero pages is treated as one`() {
        val fitted = TextPageFitting.fitToPages(totalLines = 60, targetPages = 0, base = TextPageMetrics())
        assertEquals(1, fitted.targetPages)
        assertTrue(fitted.fits)
    }

    @Test
    fun `empty text is not a division by zero`() {
        val fitted = TextPageFitting.fitToPages(totalLines = 0, targetPages = 1, base = TextPageMetrics())
        assertEquals(1, fitted.pages)
    }

    @Test
    fun `fitting never enlarges the type beyond the base size`() {
        val fitted = TextPageFitting.fitToPages(totalLines = 10, targetPages = 10, base = TextPageMetrics(fontSizePt = 9))
        assertEquals(9, fitted.metrics.fontPt)
    }
}
