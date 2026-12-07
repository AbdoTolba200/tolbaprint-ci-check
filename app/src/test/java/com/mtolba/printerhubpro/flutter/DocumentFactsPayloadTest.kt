package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.DocumentFacts
import com.mtolba.printerhubpro.printing.DocumentReadResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). Mapper only; the activity wiring is tested by nothing. */
class DocumentFactsPayloadTest {
    @Test fun `an unread document has every fact null and is not readable`() {
        val m = DocumentFactsPayload.from(null, "PDF")
        assertEquals(false, m["readable"])
        listOf("totalPages", "pageSizes", "pageSizesIncludeUnknown", "colourNeed", "duplexRelevant").forEach { assertNull(it, m[it]) }
    }

    @Test fun `an unknown page count never becomes duplex not relevant`() {
        val m = DocumentFactsPayload.from(DocumentReadResult(DocumentFacts(totalPages = null), emptyList()), "PDF")
        assertNull(m["duplexRelevant"])
        assertNull(m["totalPages"])
        assertEquals(false, m["readable"])
    }

    @Test fun `a single page is not duplex relevant and several pages are`() {
        assertEquals(false, DocumentFactsPayload.from(DocumentReadResult(DocumentFacts(totalPages = 1), emptyList()), "IMAGE")["duplexRelevant"])
        assertEquals(true, DocumentFactsPayload.from(DocumentReadResult(DocumentFacts(totalPages = 3), emptyList()), "PDF")["duplexRelevant"])
    }

    @Test fun `sizes are deduplicated and the unknown token is reported separately`() {
        val m = DocumentFactsPayload.from(
            DocumentReadResult(DocumentFacts(totalPages = 3, pageSizes = listOf("A4", "A4", "UNKNOWN")), emptyList()), "PDF")
        assertEquals(listOf("A4"), m["pageSizes"])
        assertEquals(true, m["pageSizesIncludeUnknown"])
    }

    @Test fun `no sizes read is null not an empty list`() {
        val m = DocumentFactsPayload.from(DocumentReadResult(DocumentFacts(totalPages = 1), listOf("note")), "IMAGE")
        assertNull(m["pageSizes"])
        assertNull(m["pageSizesIncludeUnknown"])
        assertEquals(listOf("note"), m["notes"])
    }

    @Test fun `colour need follows the reader and stays null when not sampled`() {
        assertEquals(true, DocumentFactsPayload.from(DocumentReadResult(DocumentFacts(totalPages = 2, colourPages = 1), emptyList()), "PDF")["colourNeed"])
        assertEquals(false, DocumentFactsPayload.from(DocumentReadResult(DocumentFacts(totalPages = 2, colourPages = 0), emptyList()), "PDF")["colourNeed"])
        assertNull(DocumentFactsPayload.from(DocumentReadResult(DocumentFacts(totalPages = 2), emptyList()), "PDF")["colourNeed"])
    }

    @Test fun `page orientations are sent page by page in page order`() {
        val m = DocumentFactsPayload.from(
            DocumentReadResult(
                DocumentFacts(totalPages = 3, pageOrientations = listOf("portrait", "landscape", "portrait")),
                emptyList()
            ), "PDF")
        // The key must be present and carry the reader's list, not a summary of it: a document that is
        // half landscape is the case the row exists for.
        assertTrue("pageOrientations key missing from the payload", m.containsKey("pageOrientations"))
        assertEquals(listOf("portrait", "landscape", "portrait"), m["pageOrientations"])
    }

    @Test fun `page orientations are null when the reader did not measure every page`() {
        // PageOrientationList.of returns null as soon as one page went unmeasured; the payload must
        // repeat that, because a short list would claim an orientation for a page nobody looked at.
        val unmeasured = DocumentReadResult(DocumentFacts(totalPages = 3), emptyList())
        assertTrue(DocumentFactsPayload.from(unmeasured, "PDF").containsKey("pageOrientations"))
        assertNull(DocumentFactsPayload.from(unmeasured, "PDF")["pageOrientations"])
        assertNull(DocumentFactsPayload.from(null, "PDF")["pageOrientations"])
    }
}
