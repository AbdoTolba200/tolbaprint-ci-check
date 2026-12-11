package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DocumentIdentity contract: the file is asked what it holds, not the writer.
 *
 * The PDFs here are built in code, the way PdfPageRotatorTest builds them, so this runs on any JVM. What that
 * proves is what the bytes say. It does not prove how Android's own PdfDocument writes a page object - only a
 * device can - and no test here claims it does; a file this reader cannot see into answers Unreadable, which is
 * the outcome that keeps the difference honest.
 *
 * This file used to pin the producer-side check as well: bytes identity, and per-page paper against a
 * ProducedDocument claim. That check and its claim type left the tree with the framework print path, because
 * nothing could call them any more. What is left here is the count reader and the policy that says what a count
 * is worth. The road-level witnesses for the count are where the roads are: DocumentIdentityLivePathTest for the
 * prepared-file submit, PrintFilesIdentityGateTest for the uri road.
 */
class DocumentIdentityTest {

    private val a4 = PageSizePt(595.0, 842.0)
    private val letter = PageSizePt(612.0, 792.0)

    /** A PDF whose page objects carry `/MediaBox [0 0 w h]`, built here so the test needs no device. */
    private fun pdf(vararg sizesPt: String): ByteArray {
        val objects = ArrayList<String>()
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = sizesPt.indices.joinToString(" ") { "${3 + it} 0 R" }
        objects.add("<< /Type /Pages /Count ${sizesPt.size} /Kids [$kids] >>")
        sizesPt.forEach { size ->
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $size] >>")
        }
        val out = StringBuilder("%PDF-1.7\n")
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { index, body ->
            offsets[index] = out.length
            out.append("${index + 1} 0 obj\n$body\nendobj\n")
        }
        val xref = out.length
        out.append("xref\n0 ${objects.size + 1}\n")
        out.append("0000000000 65535 f \n")
        objects.indices.forEach { index ->
            out.append(String.format("%010d %05d n \n", offsets[index], 0))
        }
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun bytes_that_are_not_a_pdf_are_unreadable_and_never_a_match() {
        val produced = "this is not a document".toByteArray(Charsets.UTF_8)

        val check = DocumentIdentity.verifyPageCount(produced, 1)

        assertTrue("expected Unreadable, got $check", check is DocumentIdentity.Check.Unreadable)
        assertEquals(
            DocumentIdentity.UNREADABLE_NOT_A_PDF,
            (check as DocumentIdentity.Check.Unreadable).reason,
        )
        assertFalse(
            "an unreadable file must not read as an all-clear",
            DocumentSendPolicy.decide(check) is DocumentSendPolicy.Decision.Proceed,
        )
    }

    @Test
    fun the_page_count_of_a_file_can_be_read_on_its_own() {
        // What the print service can ask of the spool: not whether it matches a source it no longer has, but
        // whether it can be counted at all. Null is "could not be read", which is not the same statement as
        // zero pages, and the row words those two differently.
        assertEquals(3, DocumentIdentity.countPages(pdf("595 842", "595 842", "595 842")))
        assertEquals(1, DocumentIdentity.countPages(pdf("595 842")))
        assertEquals(null, DocumentIdentity.countPages("not a document".toByteArray(Charsets.UTF_8)))
        assertEquals(null, DocumentIdentity.countPages(ByteArray(0)))
        // A PDF header with no page objects is still not countable: the header is not the document.
        assertEquals(null, DocumentIdentity.countPages("%PDF-1.7\nno objects here\n".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun only_a_missing_page_stops_a_send() {
        val decisions = listOf(
            DocumentIdentity.Check.Match,
            DocumentIdentity.Check.PagesMissing(2, 3),
            DocumentIdentity.Check.PageSizeChanged(1, a4, letter),
            DocumentIdentity.Check.BytesChanged,
            DocumentIdentity.Check.Unreadable(DocumentIdentity.UNREADABLE_NO_PAGE_OBJECTS),
        ).map { DocumentSendPolicy.decide(it) }

        assertTrue(decisions[0] is DocumentSendPolicy.Decision.Proceed)
        assertTrue(decisions[1] is DocumentSendPolicy.Decision.Refuse)
        assertTrue(decisions[2] is DocumentSendPolicy.Decision.Warn)
        assertTrue(decisions[3] is DocumentSendPolicy.Decision.Warn)
        assertTrue(decisions[4] is DocumentSendPolicy.Decision.Warn)
        assertEquals(1, decisions.count { it is DocumentSendPolicy.Decision.Refuse })
    }
}
