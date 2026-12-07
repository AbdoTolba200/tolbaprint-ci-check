package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import com.mtolba.printerhubpro.document.ResolvedOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 8.52: the totals a job reports are the totals that job prints.
 *
 * The bug this pins: the plan was built from each file's own facts and never saw the document's
 * resolved options, so a document set to four copies at four-up reported four impressions and one
 * sheet while four sheets went out, and [PrintJobSession.state] then told the user the print did not
 * match the plan. The app accusing its own correct output is the failure these tests exist for.
 */
class Row8_52DocumentTotalsTest {

    private fun document(pages: Int, name: String = "مستند.pdf") = PrintJobSession.Document(
        uri = "content://test/$name",
        displayName = name,
        mimeType = "application/pdf",
        sizeBytes = 1024L,
        pageCount = pages,
        textOnly = false
    )

    private fun job(
        copies: Int = 1,
        duplex: Boolean = false,
        pagesPerSheet: Int = 1,
        duplexInstructionSent: Boolean = true
    ): PrintJobSession {
        val session = PrintJobSession(
            ResolvedOptions(
                copies = copies,
                duplex = duplex,
                colorMode = null,
                paperSize = null,
                pagesPerSheet = pagesPerSheet
            )
        )
        session.setJobOptions(
            ResolvedOptions(
                copies = copies,
                duplex = duplex,
                colorMode = null,
                paperSize = null,
                pagesPerSheet = pagesPerSheet
            ),
            duplexInstructionSent
        )
        return session
    }

    @Test
    fun `four copies at four up is four sheets and the totals match`() {
        val session = job()
        session.add(document(4))
        session.setDocumentOptions(0, DocOptions(copies = 4, pagesPerSheet = 4))

        val estimate = session.estimate()
        assertEquals(16, estimate.totalImpressions)
        assertEquals(4, estimate.totalSheets)

        session.record(0, PrintJobSession.Outcome.PRINTED)
        assertEquals(16, session.printedPages())
        assertTrue(session.state()["totalsMatch"] == true)
    }

    @Test
    fun `two copies of a four page document is eight impressions and the totals match`() {
        val session = job()
        session.add(document(4))
        session.setDocumentOptions(0, DocOptions(copies = 2))

        assertEquals(8, session.estimate().totalImpressions)
        session.record(0, PrintJobSession.Outcome.PRINTED)
        assertEquals(8, session.printedPages())
        assertTrue(session.state()["totalsMatch"] == true)
    }

    @Test
    fun `a document range counts only the pages it prints`() {
        val session = job()
        session.add(document(10))
        session.setDocumentOptions(0, DocOptions(pageRange = "1-2,4"))

        val estimate = session.estimate()
        assertEquals(3, estimate.totalImpressions)
        assertEquals(3, estimate.totalSheets)
    }

    @Test
    fun `the job's own copies and n-up reach a document that overrides nothing`() {
        val session = job(copies = 2, pagesPerSheet = 2)
        session.add(document(4))

        val estimate = session.estimate()
        assertEquals(8, estimate.totalImpressions)
        assertEquals(4, estimate.totalSheets)
    }

    @Test
    fun `duplex still pairs pages inside one copy`() {
        val session = job(copies = 2, duplex = true)
        session.add(document(3))

        val estimate = session.estimate()
        assertEquals(6, estimate.totalImpressions)
        // 3 pages is 2 sheets per copy, two copies is 4 sheets, not 3.
        assertEquals(4, estimate.totalSheets)
    }

    @Test
    fun `an unreported duplex leaves the sheet count unknown instead of single sided`() {
        val session = job(duplex = true, duplexInstructionSent = false)
        session.add(document(4))

        val estimate = session.estimate()
        assertEquals(4, estimate.totalImpressions)
        assertNull(estimate.totalSheets)
        assertTrue(estimate.warnings.any { it.code == "DUPLEX_UNKNOWN" })
        assertTrue(estimate.warnings.none { it.code == "DUPLEX_ASSUMPTION" })
    }

    @Test
    fun `a document with no options keeps the numbers the file gives`() {
        val session = job()
        session.add(document(3))

        val estimate = session.estimate()
        assertEquals(3, estimate.totalImpressions)
        assertEquals(3, estimate.totalSheets)
        assertEquals(0, estimate.warnings.count { it.code == "DUPLEX_UNKNOWN" })
    }

    @Test
    fun `the plan itself applies a document's own options`() {
        val job = DocumentJobPlanner.plan(
            listOf(
                JobDocument(
                    DocumentFacts(totalPages = 4),
                    "PDF",
                    options = DocumentPlanOptions(copies = 4, pagesPerSheet = 4)
                )
            )
        )
        assertEquals(16, job.totalImpressions)
        assertEquals(4, job.totalSheets)
    }
}
