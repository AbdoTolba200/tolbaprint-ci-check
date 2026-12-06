package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 32.2: per-page orientation is read, not left null.
 *
 * The reader already measured every page's width and height to name its size and then discarded the
 * pair, so DocumentFacts.pageOrientations was never filled by a real read: only tests ever set it,
 * and a half-landscape document was analysed as if it had no orientation.
 */
class Row32_2PageOrientationTest {

    @Test
    fun `each page keeps its own orientation, in order`() {
        // PostScript points: 595x842 is A4 portrait, 842x595 is the same page landscape.
        val measured = listOf(595 to 842, 842 to 595, 595 to 842)
        assertEquals(
            listOf("portrait", "landscape", "portrait"),
            PageOrientationList.of(measured)
        )
    }

    @Test
    fun `a landscape document is all landscape`() {
        assertEquals(
            listOf("landscape", "landscape"),
            PageOrientationList.of(listOf(842 to 595, 1191 to 842))
        )
    }

    @Test
    fun `a square page is portrait, because nothing has to be rotated for it`() {
        assertEquals(listOf("portrait"), PageOrientationList.of(listOf(500 to 500)))
    }

    @Test
    fun `one unmeasured page makes the whole list unknown rather than guessed`() {
        assertNull(PageOrientationList.of(listOf(595 to 842, 0 to 0)))
        assertNull(PageOrientationList.of(listOf(595 to 842, 595 to -1)))
    }

    @Test
    fun `no pages means no answer`() {
        assertNull(PageOrientationList.of(emptyList()))
    }
}
