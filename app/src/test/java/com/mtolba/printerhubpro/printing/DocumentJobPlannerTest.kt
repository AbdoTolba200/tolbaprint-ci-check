package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §32.3/§32.6/§8.48-§8.51: a job of several documents keeps its order and its totals are honest. */
class DocumentJobPlannerTest {

    @Test
    fun `totals add up across documents`() {
        val job = DocumentJobPlanner.plan(
            listOf(
                JobDocument(DocumentFacts(totalPages = 3), "PDF"),
                JobDocument(DocumentFacts(totalPages = 4, copies = 2), "مستند Word")
            )
        )
        assertEquals(2, job.documents.size)
        assertEquals(3 + 8, job.totalImpressions)
        assertEquals(3 + 8, job.totalSheets)
    }

    @Test
    fun `document order is kept`() {
        val job = DocumentJobPlanner.plan(
            listOf(
                JobDocument(DocumentFacts(totalPages = 1), "أول"),
                JobDocument(DocumentFacts(totalPages = 2), "ثاني"),
                JobDocument(DocumentFacts(totalPages = 3), "ثالث")
            )
        )
        assertEquals(listOf(1, 2, 3), job.documents.map { it.impressions })
    }

    @Test
    fun `one unknown page count makes the job total unknown instead of a partial sum`() {
        val job = DocumentJobPlanner.plan(
            listOf(
                JobDocument(DocumentFacts(totalPages = 5), "PDF"),
                JobDocument(DocumentFacts(totalPages = null), "ملف غير معروف")
            )
        )
        assertNull(job.totalImpressions)
        assertNull(job.totalSheets)
    }

    @Test
    fun `text only documents are declared before printing`() {
        val job = DocumentJobPlanner.plan(
            listOf(
                JobDocument(DocumentFacts(totalPages = 2), "جدول بيانات", textOnly = true),
                JobDocument(DocumentFacts(totalPages = 1), "PDF")
            )
        )
        assertTrue(job.warnings.any { it.code == "TEXT_ONLY_DOCUMENTS" })
        assertTrue(job.warnings.any { it.code == "MULTI_DOCUMENT_JOB" })
    }

    @Test
    fun `warnings name the document they came from`() {
        val job = DocumentJobPlanner.plan(
            listOf(
                JobDocument(DocumentFacts(totalPages = 4, duplex = true), "PDF"),
                JobDocument(DocumentFacts(totalPages = 2), "PDF")
            )
        )
        val duplexWarning = job.warnings.firstOrNull { it.code == "DUPLEX_ASSUMPTION" }
        assertTrue(duplexWarning != null && duplexWarning.message.startsWith("المستند 1:"))
    }

    @Test
    fun `an empty job says so instead of reporting zero pages`() {
        val job = DocumentJobPlanner.plan(emptyList())
        assertTrue(job.warnings.any { it.code == "EMPTY_JOB" })
        assertNull(job.totalImpressions)
    }

    @Test
    fun `needs report paper colour and duplex without guessing`() {
        val needs = DocumentJobPlanner.needsOf(
            DocumentFacts(totalPages = 3, pageSizes = listOf("A4", "A4", "UNKNOWN"), colourPages = null)
        )
        assertEquals(listOf("A4"), needs.paperSizes)
        assertNull(needs.colourPages)
        assertTrue(needs.duplexRelevant)
        assertTrue(!needs.pagesUnknown)
    }

    @Test
    fun `recommendations are suggestions that can be changed`() {
        val suggestions = DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 10, colourPages = 0))
        assertTrue(suggestions.any { it.code == "SUGGEST_DUPLEX" })
        assertTrue(suggestions.any { it.code == "SUGGEST_DRAFT" })
        assertTrue(suggestions.all { it.message.contains("اقتراح") })
    }
}
