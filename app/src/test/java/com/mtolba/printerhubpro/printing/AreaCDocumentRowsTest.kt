package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Area C, document rows 29.2 and 32.1 to 32.6. Written against the real signatures; not compiled or
 * run by the author.
 */
class AreaCDocumentRowsTest {

    private val full = DocumentFacts(
        totalPages = 10, copies = 2, duplex = true, pageSizes = listOf("A4"),
        scannedPages = 0, colourPages = 3, blankPages = 1
    )

    private fun codes(list: List<Reason>) = list.map { it.code }

    @Test
    fun `row 29-2 the job needs carry type, pages, sizes, orientation, colour, duplex, copies, order, quality, paper, finishing and selection`() {
        val n = JobNeeds(
            pages = 10, copies = 2, colorContent = true, wantsDuplex = true, mediaSize = "A4", mediaType = "stationery",
            quality = "high", selectedPages = 4, collate = true, orientation = "landscape", pageSizes = listOf("A4", "A5"),
            finishing = "staple", fileType = "pdf"
        )
        assertEquals("pdf", n.fileType)
        assertEquals(listOf("A4", "A5"), n.pageSizes)
        assertEquals("landscape", n.orientation)
        assertEquals(true, n.collate)
        assertEquals("high", n.quality)
        assertEquals("staple", n.finishing)
        assertEquals(8, n.effectivePages)
        assertNull(JobNeeds().fileType)
    }

    @Test
    fun `row 32-1 requirements come out structured and say what the file could not tell`() {
        val r = DocumentJobPlanner.requirementsOf(full, fileType = "pdf")
        assertEquals(10, r.jobNeeds.pages)
        assertEquals(2, r.jobNeeds.copies)
        assertEquals(true, r.jobNeeds.colorContent)
        assertTrue(r.jobNeeds.wantsDuplex)
        assertEquals("A4", r.jobNeeds.mediaSize)
        assertEquals("pdf", r.jobNeeds.fileType)
        assertEquals(listOf("orientation"), r.unknownFromFile)
        assertEquals(listOf("mediaType", "quality", "finishing", "margins", "scaling"), r.needsUserChoice)
        assertEquals(listOf("trays", "supportedMedia"), r.needsPrinterData)
    }

    @Test
    fun `row 32-1 an unreadable file gives null and unknown, never a guess`() {
        val r = DocumentJobPlanner.requirementsOf(DocumentFacts())
        assertNull(r.jobNeeds.pages)
        assertNull(r.jobNeeds.colorContent)
        assertNull(r.jobNeeds.mediaSize)
        assertNull(r.jobNeeds.fileType)
        assertEquals(listOf("pages", "colour", "pageSize", "orientation"), r.unknownFromFile)
    }

    @Test
    fun `row 32-2 pages, sizes, mixed sizes, blank, scanned and colour pages are each analysed or reported`() {
        val e = DocumentPlanEstimator.estimate(
            DocumentFacts(
                totalPages = 10, pageSizes = listOf("A4", "A5", UNKNOWN_PAGE_SIZE),
                scannedPages = 2, colourPages = 3, blankPages = 1
            )
        )
        val c = codes(e.warnings)
        assertEquals(10, e.impressions)
        assertTrue("MIXED_PAGE_SIZES" in c)
        assertTrue("PAGE_SIZE_UNKNOWN" in c)
        assertTrue("SCANNED_PAGES" in c)
        assertTrue("COLOUR_CONTENT" in c)
        assertTrue("BLANK_PAGES" in c)
        val unknown = DocumentPlanEstimator.estimate(DocumentFacts())
        assertNull(unknown.impressions)
        assertTrue("PAGES_UNKNOWN" in codes(unknown.warnings))
    }

    @Test
    fun `row 32-3 paper, colour, duplex, selected pages and copies are derived from the file facts`() {
        val r = DocumentJobPlanner.requirementsOf(full.copy(selectedPages = listOf(1, 2, 99)))
        assertEquals("A4", r.jobNeeds.mediaSize)
        assertEquals(true, r.jobNeeds.colorContent)
        assertTrue(r.jobNeeds.wantsDuplex)
        assertEquals(2, r.jobNeeds.selectedPages)
        assertEquals(2, r.jobNeeds.copies)
        assertEquals(4, r.jobNeeds.effectivePages)
        assertTrue("SELECTION_OUTSIDE_DOCUMENT" in codes(DocumentPlanEstimator.estimate(full.copy(selectedPages = listOf(1, 2, 99))).warnings))
        assertNull(DocumentJobPlanner.requirementsOf(full.copy(pageSizes = listOf("A4", "A5"))).jobNeeds.mediaSize)
    }

    @Test
    fun `row 32-4 recommendations name the setting they suggest and say they can be changed`() {
        val rec = DocumentJobPlanner.recommendations(
            DocumentFacts(totalPages = 10, duplex = false, colourPages = 0, blankPages = 2, scannedPages = 0)
        )
        assertEquals(setOf("SUGGEST_DUPLEX", "SUGGEST_DRAFT", "SUGGEST_SKIP_BLANK", "SUGGEST_NUP"), codes(rec).toSet())
        assertEquals(setOf("duplex", "quality", "pages", "nup"), rec.map { it.source }.toSet())
        assertTrue(rec.all { it.textAr.contains("اقتراح") })
        val scanned = DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 10, scannedPages = 3))
        assertTrue("SUGGEST_HIGH_QUALITY" in codes(scanned))
        assertFalse("SUGGEST_NUP" in codes(scanned))
        assertFalse("SUGGEST_DRAFT" in codes(DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 10, colourPages = null))))
    }

    @Test
    fun `row 32-6 several documents keep their order and totals add up only when every count is known`() {
        val a = JobDocument(full, label = "a")
        val b = JobDocument(DocumentFacts(totalPages = 5, pageSizes = listOf("A5")), label = "b")
        val job = DocumentJobPlanner.plan(listOf(a, b))
        assertEquals(2, job.documents.size)
        assertEquals(20, job.documents[0].impressions)
        assertEquals(5, job.documents[1].impressions)
        assertEquals(25, job.totalImpressions)
        assertEquals(15, job.totalSheets)
        assertTrue(job.estimated)
        val c = codes(job.warnings)
        assertTrue("MULTI_DOCUMENT_JOB" in c)
        assertTrue("MIXED_JOB_PAGE_SIZES" in c)
        val reversed = DocumentJobPlanner.plan(listOf(b, a))
        assertEquals(5, reversed.documents[0].impressions)
        val unknown = DocumentJobPlanner.plan(listOf(a, JobDocument(DocumentFacts())))
        assertNull(unknown.totalImpressions)
        assertNull(unknown.totalSheets)
        assertTrue("EMPTY_JOB" in codes(DocumentJobPlanner.plan(emptyList()).warnings))
    }
}
