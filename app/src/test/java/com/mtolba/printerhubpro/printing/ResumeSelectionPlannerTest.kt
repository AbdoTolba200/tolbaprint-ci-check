package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeSelectionPlannerTest {

    @Test
    fun `page list becomes a normalized range`() {
        val plan = planResumeSelection("", 20, "3-7, 9")
        assertTrue(plan.ok)
        assertEquals("3-7,9", plan.range)
        assertEquals(listOf(3, 4, 5, 6, 7, 9), plan.pages)
        assertTrue(plan.outsideOriginalSelection.isEmpty())
        assertTrue(plan.totalPagesKnown)
        assertNull(plan.error)
    }

    @Test
    fun `unsorted duplicates collapse`() {
        val plan = planResumeSelection("", 20, "9,3,4,5,4")
        assertEquals("3-5,9", plan.range)
        assertEquals(listOf(3, 4, 5, 9), plan.pages)
    }

    @Test
    fun `pages outside the original selection are listed`() {
        val plan = planResumeSelection("2-4", 20, "3-7, 9")
        assertEquals(listOf(5, 6, 7, 9), plan.outsideOriginalSelection)
        assertEquals("3-7,9", plan.range)
    }

    @Test
    fun `whole document original means nothing is outside`() {
        val plan = planResumeSelection("الكل", 10, "2-4")
        assertTrue(plan.outsideOriginalSelection.isEmpty())
    }

    @Test
    fun `page beyond the document is refused with the real count`() {
        val plan = planResumeSelection("", 5, "9")
        assertFalse(plan.ok)
        assertNotNull(plan.error)
        assertTrue(plan.error!!.contains("5"))
        assertNull(plan.range)
    }

    @Test
    fun `arabic indic digits are accepted`() {
        val plan = planResumeSelection("", 10, "٣-٥")
        assertEquals("3-5", plan.range)
        assertEquals(listOf(3, 4, 5), plan.pages)
    }

    @Test
    fun `garbage is refused`() {
        assertFalse(planResumeSelection("", 10, "3-x").ok)
        assertFalse(planResumeSelection("", 10, "7-3").ok)
        assertFalse(planResumeSelection("", 10, "0").ok)
        assertFalse(planResumeSelection("", 10, "").ok)
    }

    @Test
    fun `unknown total still allows a selection but says so`() {
        val plan = planResumeSelection("", null, "3-4")
        assertTrue(plan.ok)
        assertFalse(plan.totalPagesKnown)
        assertTrue(plan.outsideOriginalSelection.isEmpty())
    }

    @Test
    fun `range formatting keeps single pages and runs`() {
        assertEquals("7", formatPageRanges(listOf(7)))
        assertEquals("3-5,9-10", formatPageRanges(listOf(3, 4, 5, 9, 10)))
        assertEquals("", formatPageRanges(emptyList()))
    }

    @Test
    fun `tokens parse or fail without guessing`() {
        assertEquals(listOf(3, 4, 5, 9), parsePageTokens("3-5,9"))
        assertNull(parsePageTokens("abc"))
        assertNull(parsePageTokens("3,,x"))
    }
}
