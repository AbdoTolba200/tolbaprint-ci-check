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
        assertEquals(listOf("A4"), facts.pageSizes)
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
        assertTrue(facts.pageSizes.all { it == TextDocumentFacts.PAGE_SIZE })
    }

    @Test
    fun `text facts carry no guessed scan or duplex state`() {
        val facts = TextDocumentFacts.factsFor("x")
        assertEquals(null, facts.scannedPages)
        assertEquals(false, facts.duplex)
        assertEquals(1, facts.copies)
    }
}
