package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Spec §8.33. A4 is 595 pt wide and 842 pt tall; with 36 pt margins that leaves 523 x 770 pt of text,
 * so 55 lines portrait and 37 lines landscape. Those numbers are worked out here, not read back.
 */
class TextPageOrientationTest {

    @Test
    fun `the default page is portrait`() {
        val metrics = TextPageMetrics()
        assertEquals(PageOrientation.PORTRAIT, metrics.orientation)
        assertEquals(55, metrics.linesPerPage)
        assertEquals(523, metrics.textWidthPt)
    }

    @Test
    fun `a landscape page swaps the paper and holds fewer lines`() {
        val metrics = TextPageMetrics().withOrientation(PageOrientation.LANDSCAPE)
        assertEquals(PageOrientation.LANDSCAPE, metrics.orientation)
        assertEquals(595, metrics.pageHeightPt)
        assertEquals(842, metrics.pageWidthPt)
        assertEquals(37, metrics.linesPerPage)
        assertEquals(770, metrics.textWidthPt)
    }

    @Test
    fun `going back to portrait restores the portrait page`() {
        val back = TextPageMetrics().withOrientation(PageOrientation.LANDSCAPE).withOrientation(PageOrientation.PORTRAIT)
        assertEquals(842, back.pageHeightPt)
        assertEquals(595, back.pageWidthPt)
        assertEquals(55, back.linesPerPage)
    }

    @Test
    fun `orientation survives a font size change`() {
        val metrics = TextPageMetrics().withOrientation(PageOrientation.LANDSCAPE).withFontSize(24)
        assertEquals(PageOrientation.LANDSCAPE, metrics.orientation)
        assertEquals(18, metrics.linesPerPage)
    }

    @Test
    fun `portrait and landscape both report an Arabic label`() {
        assertEquals("طولي", PageOrientation.PORTRAIT.label)
        assertEquals("عرضي", PageOrientation.LANDSCAPE.label)
    }
}
