package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §32.2: a text document's page count is the count the print path will produce. */
class TextDocumentFactsTest {

    @Test
    fun `a short document is one A4 page`() {
        val facts = TextDocumentFacts.factsFor("سطر أول\nسطر ثان")
        assertEquals(1, facts.totalPages)
        // A4 is our layout choice, not a reading of the file, so no page size is claimed.
        assertTrue(facts.pageSizes.isEmpty())
        assertEquals("A4", TextDocumentFacts.PAGE_SIZE)
        assertEquals(0, facts.colourPages)
    }

    @Test
    fun `the page count matches the splitter the adapter uses`() {
        val text = (1..(TextDocumentFacts.LINES_PER_PAGE * 2 + 5)).joinToString("\n") { "line $it" }
        val facts = TextDocumentFacts.factsFor(text)
        assertEquals(3, facts.totalPages)
        assertEquals(TextPageSplitter.split(text, TextDocumentFacts.LINES_PER_PAGE).size, facts.totalPages)
    }

    @Test
    fun `a long spreadsheet with many rows becomes several pages`() {
        val text = (1..200).joinToString("\n") { "row $it" }
        val facts = TextDocumentFacts.factsFor(text)
        assertTrue(facts.totalPages!! >= 4)
        assertTrue(facts.pageSizes.isEmpty())
    }

    @Test
    fun `text facts carry no guessed scan or duplex state`() {
        val facts = TextDocumentFacts.factsFor("x")
        assertEquals(null, facts.scannedPages)
        assertEquals(false, facts.duplex)
        assertEquals(1, facts.copies)
    }
}
