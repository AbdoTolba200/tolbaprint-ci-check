package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §8.13. Every expected page list here is written out by hand from what the user typed. */
class PageSelectionTest {

    @Test
    fun `an empty spec means every page`() {
        assertNull(PageSelection.parse("", 10).pages)
        assertNull(PageSelection.parse("   ", 10).pages)
        assertTrue(PageSelection.parse("", 10).all)
    }

    @Test
    fun `a single page and a range are both honoured`() {
        assertEquals(listOf(1, 2, 3, 7), PageSelection.parse("1-3,7", 10).pages)
        assertEquals(listOf(4), PageSelection.parse("4", 10).pages)
    }

    @Test
    fun `duplicates and disorder are merged into one sorted list`() {
        assertEquals(listOf(1, 2, 3, 5), PageSelection.parse("5,3,1-2,2", 10).pages)
    }

    @Test
    fun `the Arabic comma separates tokens too`() {
        assertEquals(listOf(2, 5), PageSelection.parse("2،5", 10).pages)
    }

    @Test
    fun `a range past the end is cut at the last page and said once`() {
        val parsed = PageSelection.parse("3-100", 5)
        assertEquals(listOf(3, 4, 5), parsed.pages)
        assertEquals(1, parsed.notes.size)
    }

    @Test
    fun `a page beyond the document is dropped and named`() {
        val parsed = PageSelection.parse("2,9", 5)
        assertEquals(listOf(2), parsed.pages)
        assertTrue(parsed.notes.any { it.contains("9") })
    }

    @Test
    fun `a reversed range is refused rather than guessed`() {
        val parsed = PageSelection.parse("5-3", 10)
        assertEquals(emptyList<Int>(), parsed.pages)
        assertTrue(parsed.notes.any { it.contains("5-3") })
    }

    @Test
    fun `nonsense tokens are dropped and the rest still prints`() {
        val parsed = PageSelection.parse("1,abc,0,4", 10)
        assertEquals(listOf(1, 4), parsed.pages)
        assertEquals(2, parsed.notes.size)
    }

    @Test
    fun `nothing valid left is not the same as every page`() {
        val parsed = PageSelection.parse("99-100", 5)
        assertFalse(parsed.all)
        assertEquals(emptyList<Int>(), parsed.pages)
        assertTrue(parsed.notes.isNotEmpty())
    }

    @Test
    fun `an unknown page count still honours the spec`() {
        assertEquals(listOf(1, 2, 3), PageSelection.parse("1-3", null).pages)
    }
}
