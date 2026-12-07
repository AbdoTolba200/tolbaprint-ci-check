package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 8.52 / 6.19: a document's own options reach the submit arguments.
 *
 * The host resolved every override (copies, duplex, colour, paper, pages per side, page range) into the
 * options the state shows, but pages per side was never laid over the job's submit arguments, so a
 * document set to print four pages to a sheet was still sent as one. These pin the merge: the override
 * lands, the job's other arguments stay the job's, and a value that is not an override leaves the job's.
 */
class Row8_52PerDocumentOptionsTest {

    private val jobArguments: Map<String, Any?> = mapOf(
        PrintJobArgs.COPIES to 1,
        PrintJobArgs.COLOR_MODE to "COLOR",
        PrintJobArgs.PAPER_SIZE to "A4",
        PrintJobArgs.DUPLEX_MODE to "SIMPLEX",
        PrintJobArgs.PAGES_PER_SHEET to 1,
        PrintJobArgs.PAGE_RANGE to "All"
    )

    @Test
    fun `a document's own pages per side reaches the submit arguments`() {
        val merged = PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(pagesPerSheet = 4))
        assertEquals(4, merged[PrintJobArgs.PAGES_PER_SHEET] as Int)
        // Only the override moved: the job's own colour, paper and copies are untouched.
        assertEquals("COLOR", merged[PrintJobArgs.COLOR_MODE] as String)
        assertEquals("A4", merged[PrintJobArgs.PAPER_SIZE] as String)
        assertEquals(1, merged[PrintJobArgs.COPIES] as Int)
    }

    @Test
    fun `a document that overrides nothing keeps the job's pages per side`() {
        val merged = PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(copies = 3))
        assertEquals(1, merged[PrintJobArgs.PAGES_PER_SHEET] as Int)
        assertEquals(3, merged[PrintJobArgs.COPIES] as Int)
    }

    @Test
    fun `zero or negative pages per side is not an override`() {
        assertEquals(1, PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(pagesPerSheet = 0))[PrintJobArgs.PAGES_PER_SHEET] as Int)
        assertEquals(1, PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(pagesPerSheet = -2))[PrintJobArgs.PAGES_PER_SHEET] as Int)
    }

    @Test
    fun `every override lands together and nothing else changes`() {
        val merged = PrintJobArgs.withDocumentOptions(
            jobArguments,
            DocOptions(
                copies = 2,
                duplex = true,
                colorMode = "MONO",
                paperSize = "A5",
                pagesPerSheet = 2,
                pageRange = "1-3"
            )
        )
        assertEquals(2, merged[PrintJobArgs.COPIES] as Int)
        assertEquals("DUPLEX_LONG", merged[PrintJobArgs.DUPLEX_MODE] as String)
        assertEquals("MONO", merged[PrintJobArgs.COLOR_MODE] as String)
        assertEquals("A5", merged[PrintJobArgs.PAPER_SIZE] as String)
        assertEquals(2, merged[PrintJobArgs.PAGES_PER_SHEET] as Int)
        assertEquals("1-3", merged[PrintJobArgs.PAGE_RANGE] as String)
    }
}
