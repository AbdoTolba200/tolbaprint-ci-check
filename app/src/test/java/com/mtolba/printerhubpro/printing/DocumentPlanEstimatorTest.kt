package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentPlanEstimatorTest {

    @Test
    fun `simplex sheets equal impressions`() {
        val estimate = DocumentPlanEstimator.estimate(DocumentFacts(totalPages = 5, copies = 2))
        assertEquals(10, estimate.impressions)
        assertEquals(10, estimate.sheets)
        assertFalse(estimate.estimated)
    }

    @Test
    fun `duplex halves the sheets and says the odd page is single sided`() {
        val estimate = DocumentPlanEstimator.estimate(DocumentFacts(totalPages = 5, duplex = true))
        assertEquals(5, estimate.impressions)
        assertEquals(3, estimate.sheets)
        assertTrue(estimate.estimated)
        assertTrue(estimate.warnings.any { it.code == "LAST_SHEET_SINGLE_SIDED" })
        assertTrue(estimate.warnings.any { it.code == "DUPLEX_ASSUMPTION" })
    }

    @Test
    fun `selection limits the impressions and ignores pages outside the document`() {
        val estimate = DocumentPlanEstimator.estimate(
            DocumentFacts(totalPages = 10, selectedPages = listOf(1, 2, 3, 12), copies = 2)
        )
        assertEquals(6, estimate.impressions)
        assertTrue(estimate.warnings.any { it.code == "SELECTION_OUTSIDE_DOCUMENT" })
    }

    @Test
    fun `unknown page count gives no numbers, only an honest warning`() {
        val estimate = DocumentPlanEstimator.estimate(DocumentFacts(totalPages = null))
        assertNull(estimate.impressions)
        assertNull(estimate.sheets)
        assertTrue(estimate.estimated)
        assertTrue(estimate.warnings.any { it.code == "PAGES_UNKNOWN" })
    }

    @Test
    fun `mixed page sizes and scanned pages are reported`() {
        val estimate = DocumentPlanEstimator.estimate(
            DocumentFacts(totalPages = 4, pageSizes = listOf("A4", "A4", "A5"), scannedPages = 2, colourPages = 1)
        )
        assertTrue(estimate.warnings.any { it.code == "MIXED_PAGE_SIZES" })
        assertTrue(estimate.warnings.any { it.code == "SCANNED_PAGES" })
        assertTrue(estimate.warnings.any { it.code == "COLOUR_CONTENT" })
        assertEquals(4, estimate.sheets)
    }

    @Test
    fun `copies below one are treated as one`() {
        val estimate = DocumentPlanEstimator.estimate(DocumentFacts(totalPages = 3, copies = 0))
        assertEquals(3, estimate.impressions)
    }
}
