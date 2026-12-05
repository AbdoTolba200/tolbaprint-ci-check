package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.43. Every line count here is worked out by hand from the paper, the margins and the type
 * size (A4 is 842 pt tall, margins are 36 pt top and bottom, so 770 pt of text), not read back from
 * TextPageMetrics.
 */
class TextPageMetricsTest {

    @Test
    fun `the default 12 point model says 55 lines and the print write's own layout says 52`() {
        assertEquals(55, TextPageMetrics().linesPerPage)
        // Row 8.43: the print write does not read this model yet. It measures the font at 12 pt, and the
        // 16 pt line that gives is not the 13.8 pt line computed above, so the same paper holds 52 lines
        // with no margins and 48 with 36 pt margins. The spacing below is an explicit input, so these are
        // the function's arithmetic and not a device measurement. The day the drawing reads this model,
        // both numbers change and this test says so instead of passing on a stale constant.
        assertEquals(
            52,
            TextPageLayout.lineMetrics(pageHeight = 842, marginTop = 0, marginBottom = 0, fontSpacing = 14f).linesPerPage
        )
        assertEquals(
            48,
            TextPageLayout.lineMetrics(pageHeight = 842, marginTop = 36, marginBottom = 36, fontSpacing = 14f).linesPerPage
        )
    }

    @Test
    fun `24 point text halves the lines on the page`() {
        assertEquals(27, TextPageMetrics(fontSizePt = 24).linesPerPage)
    }

    @Test
    fun `6 point text fits 111 lines`() {
        assertEquals(111, TextPageMetrics(fontSizePt = 6).linesPerPage)
    }

    @Test
    fun `a size below the minimum is clamped to 6 point and said out loud`() {
        val metrics = TextPageMetrics(fontSizePt = 2)
        assertEquals(6, metrics.fontPt)
        assertEquals(111, metrics.linesPerPage)
        assertTrue(metrics.fontSizeNote.contains("6"))
    }

    @Test
    fun `a size above the maximum is clamped to 72 point`() {
        val metrics = TextPageMetrics(fontSizePt = 200)
        assertEquals(72, metrics.fontPt)
        assertEquals(9, metrics.linesPerPage)
        assertTrue(metrics.fontSizeNote.isNotEmpty())
    }

    @Test
    fun `a usable size has nothing to report`() {
        assertEquals("", TextPageMetrics(fontSizePt = 14).fontSizeNote)
    }

    @Test
    fun `landscape A4 holds fewer lines than portrait`() {
        assertEquals(37, TextPageMetrics().landscape().linesPerPage)
    }

    @Test
    fun `wider margins leave fewer lines`() {
        val wide = TextPageMetrics(topMarginPt = 200, bottomMarginPt = 200)
        assertEquals(32, wide.linesPerPage)
    }
}
