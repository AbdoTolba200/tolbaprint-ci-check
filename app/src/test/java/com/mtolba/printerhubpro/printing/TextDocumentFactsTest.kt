package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §32.2: a text document's page count is the count the print path will produce. */
class TextDocumentFactsTest {

    /** The print write's own fallback: A4 at 12 pt, no margins, a 16 px line. */
    private val a4 = TextPageLayout.LineMetrics(lineHeight = 16, linesPerPage = 52)

    @Test
    fun `a short document is one A4 page`() {
        val facts = TextDocumentFacts.factsFor("سطر أول\nسطر ثان", a4)
        assertEquals(1, facts.totalPages)
        // A4 is our layout choice, not a reading of the file, so no page size is claimed.
        assertTrue(facts.pageSizes.isEmpty())
        assertEquals("A4", TextDocumentFacts.PAGE_SIZE)
        assertEquals(0, facts.colourPages)
    }

    @Test
    fun `the page count matches the splitter the adapter uses`() {
        val text = (1..(a4.linesPerPage * 2 + 5)).joinToString("\n") { "line $it" }
        val facts = TextDocumentFacts.factsFor(text, a4)
        assertEquals(3, facts.totalPages)
        assertEquals(TextPageSplitter.split(text, a4.linesPerPage).size, facts.totalPages)
    }

    @Test
    fun `a long spreadsheet with many rows becomes several pages`() {
        val text = (1..200).joinToString("\n") { "row $it" }
        val facts = TextDocumentFacts.factsFor(text, a4)
        assertTrue(facts.totalPages!! >= 4)
        assertTrue(facts.pageSizes.isEmpty())
    }

    @Test
    fun `text facts carry no guessed scan or duplex state`() {
        val facts = TextDocumentFacts.factsFor("x", a4)
        assertEquals(null, facts.scannedPages)
        assertEquals(false, facts.duplex)
        assertEquals(1, facts.copies)
    }

    @Test
    fun `a different print layout gives a different count for the same text`() {
        val text = (1..130).joinToString("\n") { "line $it" }
        assertEquals(3, TextDocumentFacts.factsFor(text, a4).totalPages ?: -1)
        assertEquals(
            7,
            TextDocumentFacts.factsFor(text, TextPageLayout.LineMetrics(lineHeight = 16, linesPerPage = 20)).totalPages ?: -1
        )
    }

    @Test
    fun `an empty document is one page, never zero`() {
        assertEquals(1, TextDocumentFacts.factsFor("", a4).totalPages ?: -1)
    }

    @Test
    fun `the shared decoder reads Arabic utf8 and keeps line breaks`() {
        val source = "السطر الأول\nالسطر الثاني"
        assertEquals(source, TextSourceText.decode(source.toByteArray(Charsets.UTF_8)))
    }
}
