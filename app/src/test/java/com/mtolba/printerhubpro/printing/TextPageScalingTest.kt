package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.12. On A4 with 36 pt margins there are 770 pt of text, so at 12 pt and 1.15 spacing a page
 * holds 55 lines; every count below is worked out from that by hand.
 */
class TextPageScalingTest {

    @Test
    fun `100 percent keeps the page exactly as it was`() {
        val scaled = TextPageScaling.scale(TextPageMetrics(), 100)
        assertEquals(12, scaled.metrics.fontPt)
        assertEquals(55, scaled.metrics.linesPerPage)
        assertEquals("", scaled.note)
    }

    @Test
    fun `50 percent halves the type and doubles the lines`() {
        val scaled = TextPageScaling.scale(TextPageMetrics(), 50)
        assertEquals(6, scaled.metrics.fontPt)
        assertEquals(111, scaled.metrics.linesPerPage)
    }

    @Test
    fun `150 percent gives 18 point type and 37 lines`() {
        val scaled = TextPageScaling.scale(TextPageMetrics(), 150)
        assertEquals(18, scaled.metrics.fontPt)
        assertEquals(37, scaled.metrics.linesPerPage)
    }

    @Test
    fun `200 percent gives 24 point type`() {
        assertEquals(24, TextPageScaling.scale(TextPageMetrics(), 200).metrics.fontPt)
    }

    @Test
    fun `a percentage above the maximum is clamped to 200 and reported`() {
        val scaled = TextPageScaling.scale(TextPageMetrics(), 400)
        assertEquals(200, scaled.percent)
        assertEquals(24, scaled.metrics.fontPt)
        assertTrue(scaled.note.contains("200"))
    }

    @Test
    fun `a percentage below the minimum is clamped to 50 and reported`() {
        val scaled = TextPageScaling.scale(TextPageMetrics(), 10)
        assertEquals(50, scaled.percent)
        assertEquals(6, scaled.metrics.fontPt)
        assertTrue(scaled.note.isNotEmpty())
    }

    @Test
    fun `scaling a large page down stays inside the smallest allowed type`() {
        val scaled = TextPageScaling.scale(TextPageMetrics(fontSizePt = 20), 50)
        assertEquals(10, scaled.metrics.fontPt)
        assertEquals("", scaled.note)
    }
}
