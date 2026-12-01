package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 7d P1: duplex sheet arithmetic and the odd-page warning. */
class DocumentPlanEstimatorArithmeticTest {

    private fun facts(pages: Int?, copies: Int = 1, duplex: Boolean = false, selected: List<Int>? = null) =
        DocumentFacts(
            totalPages = pages,
            copies = copies,
            duplex = duplex,
            selectedPages = selected
        )

    @Test
    fun `three pages two copies duplex is four sheets`() {
        val e = DocumentPlanEstimator.estimate(facts(pages = 3, copies = 2, duplex = true))
        assertEquals(6, e.impressions)
        assertEquals(4, e.sheets)
    }

    @Test
    fun `two pages two copies duplex is two sheets`() {
        val e = DocumentPlanEstimator.estimate(facts(pages = 2, copies = 2, duplex = true))
        assertEquals(4, e.impressions)
        assertEquals(2, e.sheets)
    }

    @Test
    fun `four pages one copy duplex is two sheets`() {
        val e = DocumentPlanEstimator.estimate(facts(pages = 4, duplex = true))
        assertEquals(2, e.sheets)
    }

    @Test
    fun `single sided sheets equal impressions`() {
        val e = DocumentPlanEstimator.estimate(facts(pages = 5, copies = 3))
        assertEquals(15, e.sheets)
    }

    @Test
    fun `odd page warning is keyed on pages not impressions`() {
        // 2 pages x 3 copies: 6 impressions (even) but every copy ends on a single-sided face.
        val even = DocumentPlanEstimator.estimate(facts(pages = 2, copies = 3, duplex = true))
        assertFalse(even.warnings.any { it.code == "LAST_SHEET_SINGLE_SIDED" })

        // 3 pages x 1 copy: 3 impressions (odd) and a single-sided last face.
        val odd = DocumentPlanEstimator.estimate(facts(pages = 3, copies = 1, duplex = true))
        assertTrue(odd.warnings.any { it.code == "LAST_SHEET_SINGLE_SIDED" })

        // 3 pages x 2 copies: 6 impressions (even), but each copy still ends single sided.
        val threeTwo = DocumentPlanEstimator.estimate(facts(pages = 3, copies = 2, duplex = true))
        assertTrue(threeTwo.warnings.any { it.code == "LAST_SHEET_SINGLE_SIDED" })
    }

    @Test
    fun `selection drives the arithmetic`() {
        val e = DocumentPlanEstimator.estimate(facts(pages = 10, copies = 2, duplex = true, selected = listOf(1, 2, 3)))
        assertEquals(6, e.impressions)
        assertEquals(4, e.sheets)
    }

    @Test
    fun `unknown pages stay null and say so`() {
        val e = DocumentPlanEstimator.estimate(facts(pages = null, duplex = true))
        assertEquals(null, e.impressions)
        assertEquals(null, e.sheets)
        assertTrue(e.warnings.any { it.code == "PAGES_UNKNOWN" })
    }
}
