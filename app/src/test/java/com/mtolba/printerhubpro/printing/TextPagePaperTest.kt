package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Spec §8.24. With 36 pt margins the text block is 720 pt tall on Letter, 770 on A4 and 523 on A5, so
 * 52, 55 and 37 lines at 12 pt; landscape Letter is 540 pt tall and 720 wide, so 39 lines.
 */
class TextPagePaperTest {

    @Test
    fun `the default page is A4`() {
        assertEquals(TextPaperSize.A4, TextPageMetrics().paperSize())
        assertEquals(55, TextPageMetrics().linesPerPage)
    }

    @Test
    fun `Letter paper holds 52 lines`() {
        val metrics = TextPageMetrics().withPaper(TextPaperSize.LETTER)
        assertEquals(52, metrics.linesPerPage)
        assertEquals(540, metrics.textWidthPt)
    }

    @Test
    fun `A5 paper holds 37 lines`() {
        assertEquals(37, TextPageMetrics().withPaper(TextPaperSize.A5).linesPerPage)
    }

    @Test
    fun `changing the paper keeps a landscape job landscape`() {
        val metrics = TextPageMetrics().withOrientation(PageOrientation.LANDSCAPE).withPaper(TextPaperSize.LETTER)
        assertEquals(PageOrientation.LANDSCAPE, metrics.orientation)
        assertEquals(39, metrics.linesPerPage)
        assertEquals(720, metrics.textWidthPt)
    }

    @Test
    fun `the paper can be read back from the dimensions`() {
        assertEquals(TextPaperSize.LETTER, TextPageMetrics().withPaper(TextPaperSize.LETTER).paperSize())
        assertEquals(TextPaperSize.A5, TextPageMetrics().withPaper(TextPaperSize.A5).paperSize())
    }

    @Test
    fun `paper labels are what the sheet shows`() {
        assertEquals("A4", TextPaperSize.A4.label)
        assertEquals("Letter", TextPaperSize.LETTER.label)
        assertEquals("A5", TextPaperSize.A5.label)
    }
}
