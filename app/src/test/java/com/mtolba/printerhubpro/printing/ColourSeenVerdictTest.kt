package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Extends, and does not replace, the existing ColourSampleAggregator tests. Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class ColourSeenVerdictTest {
    @Test fun `colour in a partial sample is seen`() =
        assertEquals(true, ColourSeenVerdict.of(listOf(true, false), 2, 50))

    @Test fun `grey in a partial sample is never reported as no colour`() =
        assertNull(ColourSeenVerdict.of(listOf(false, false), 2, 50))

    @Test fun `all pages sampled and grey is no colour`() =
        assertEquals(false, ColourSeenVerdict.of(listOf(false, false, false), 3, 3))

    @Test fun `a page that did not render keeps grey unknown`() =
        assertNull(ColourSeenVerdict.of(listOf(false, null), 2, 2))

    @Test fun `colour is seen even when another page did not render`() =
        assertEquals(true, ColourSeenVerdict.of(listOf(null, true), 2, 2))

    @Test fun `colour need follows colour seen then the page count`() {
        val partial = DocumentReadResult(DocumentFacts(totalPages = 50, colourPages = null), emptyList(), colourSeen = true)
        assertEquals(true, partial.colourNeed)
        assertNull(DocumentReadResult(DocumentFacts(totalPages = 50), emptyList()).colourNeed)
        assertEquals(false, DocumentReadResult(DocumentFacts(totalPages = 2, colourPages = 0), emptyList()).colourNeed)
    }
}
