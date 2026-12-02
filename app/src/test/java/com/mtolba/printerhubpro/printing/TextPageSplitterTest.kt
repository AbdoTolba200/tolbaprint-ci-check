package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §8.2/§8.51: the page count the confirm sheet shows is the page count that gets printed. */
class TextPageSplitterTest {

    @Test
    fun `lines are split into full pages with the remainder on the last one`() {
        val text = (1..7).joinToString("\n") { "line $it" }
        val pages = TextPageSplitter.split(text, 3)
        assertEquals(3, pages.size)
        assertEquals(3, pages[0].size)
        assertEquals(3, pages[1].size)
        assertEquals(1, pages[2].size)
        assertEquals("line 7", pages[2].first())
    }

    @Test
    fun `empty text is one empty page not zero pages`() {
        val pages = TextPageSplitter.split("", 40)
        assertEquals(1, pages.size)
        assertEquals(1, pages[0].size)
        assertEquals("", pages[0][0])
    }

    @Test
    fun `windows line endings do not create an extra page`() {
        val pages = TextPageSplitter.split("a\r\nb\r\nc", 40)
        assertEquals(1, pages.size)
        assertEquals(listOf("a", "b", "c"), pages[0])
    }

    @Test
    fun `a page size below one still yields whole pages`() {
        val pages = TextPageSplitter.split("a\nb", 0)
        assertEquals(2, pages.size)
        assertTrue(pages.all { it.size == 1 })
    }
}
