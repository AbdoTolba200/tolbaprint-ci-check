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
 * The case this row exists for is "a page dropped in the render": a claim of three pages against a file that
 * holds two. Delete the page-count comparison in DocumentIdentity.verify and that test goes red while the
 * happy path stays green, which is the mutation that separates this witness from a rubber stamp.
 */
class DocumentIdentityTest {

    private val a4 = PageSizePt(595.0, 842.0)
    private val letter = PageSizePt(612.0, 792.0)

    /** A PDF whose page objects carry `/MediaBox [0 0 w h]`, built here so the test needs no device. */
    private fun pdf(
        vararg sizesPt: String,
        pageExtra: String = "",
        withMediaBox: Boolean = true,
    ): ByteArray {
        val objects = ArrayList<String>()
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = sizesPt.indices.joinToString(" ") { "${3 + it} 0 R" }
        objects.add("<< /Type /Pages /Count ${sizesPt.size} /Kids [$kids] >>")
        sizesPt.forEach { size ->
            val box = if (withMediaBox) "/MediaBox [0 0 $size]" else ""
            objects.add("<< /Type /Page /Parent 2 0 R $box $pageExtra >>")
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

    private fun claimFor(produced: ByteArray, sourcePages: Int, vararg sizes: PageSizePt): ProducedDocument =
        ProducedDocument.of(sourcePages, sizes.toList(), produced)

    @Test
    fun a_file_that_holds_what_the_source_said_is_a_match() {
        val produced = pdf("595 842", "595 842", "595 842")
        val claim = claimFor(produced, 3, a4)

        val check = DocumentIdentity.verify(produced, claim)

        assertTrue("expected Match, got $check", check is DocumentIdentity.Check.Match)
        assertTrue(DocumentSendPolicy.decide(check) is DocumentSendPolicy.Decision.Proceed)
    }

    @Test
    fun a_page_dropped_in_the_render_is_caught_by_the_count() {
        // The source had three pages; the file that came out of the render holds two.
        val produced = pdf("595 842", "595 842")
        val claim = claimFor(produced, 3, a4)

        val check = DocumentIdentity.verify(produced, claim)

        assertTrue("expected PagesMissing, got $check", check is DocumentIdentity.Check.PagesMissing)
        check as DocumentIdentity.Check.PagesMissing
        assertEquals(2, check.found)
        assertEquals(3, check.expected)
        val decision = DocumentSendPolicy.decide(check)
        assertTrue("a missing page must refuse the send, got $decision",
            decision is DocumentSendPolicy.Decision.Refuse)
        assertEquals(DocumentSendPolicy.CODE_PAGES_MISSING, (decision as DocumentSendPolicy.Decision.Refuse).code)
    }

    @Test
    fun a_re_encode_at_another_paper_size_is_caught() {
        // Three pages, as the source said, but rendered on Letter instead of A4.
        val produced = pdf("612 792", "612 792", "612 792")
        val claim = claimFor(produced, 3, a4)

        val check = DocumentIdentity.verify(produced, claim)

        assertTrue("expected PageSizeChanged, got $check", check is DocumentIdentity.Check.PageSizeChanged)
        check as DocumentIdentity.Check.PageSizeChanged
        assertEquals(1, check.page)
        assertTrue(DocumentSendPolicy.decide(check) is DocumentSendPolicy.Decision.Warn)
    }

    @Test
    fun a_turned_page_is_not_a_different_paper() {
        // The render turned the page: the file's MediaBox has width and height exchanged.
        val produced = pdf("842 595")
        val claim = claimFor(produced, 1, a4)

        val check = DocumentIdentity.verify(produced, claim)

        assertTrue("a turn is not a size change, got $check", check is DocumentIdentity.Check.Match)
    }

    @Test
    fun bytes_that_changed_after_the_claim_are_caught_by_length_and_by_digest() {
        val produced = pdf("595 842", "595 842")
        val claim = claimFor(produced, 2, a4)

        val appended = produced + byteArrayOf(0x0A)
        assertTrue(DocumentIdentity.verify(appended, claim) is DocumentIdentity.Check.BytesChanged)

        // Same length, one byte different: the digest is doing the work, not the length.
        val flipped = produced.copyOf()
        flipped[flipped.size / 2] = (flipped[flipped.size / 2].toInt() xor 0x01).toByte()
        assertEquals(produced.size, flipped.size)
        val sameLength = DocumentIdentity.verify(flipped, claim)
        assertTrue("expected BytesChanged, got $sameLength", sameLength is DocumentIdentity.Check.BytesChanged)
        assertTrue(DocumentSendPolicy.decide(sameLength) is DocumentSendPolicy.Decision.Warn)
    }

    @Test
    fun a_page_that_does_not_carry_its_own_size_is_unreadable_and_never_a_pass() {
        // A page inheriting /MediaBox from an ancestor node: this reader will not guess the size.
        val produced = pdf("", withMediaBox = false)
        val claim = claimFor(produced, 1, a4)

        val check = DocumentIdentity.verify(produced, claim)

        assertTrue("expected Unreadable, got $check", check is DocumentIdentity.Check.Unreadable)
        assertEquals(
            DocumentIdentity.UNREADABLE_PAGE_SIZE_NOT_IN_PAGE,
            (check as DocumentIdentity.Check.Unreadable).reason,
        )
        val decision = DocumentSendPolicy.decide(check)
        assertTrue("unreadable prints with a warning, got $decision",
            decision is DocumentSendPolicy.Decision.Warn)
        assertEquals(DocumentSendPolicy.CODE_UNREADABLE, (decision as DocumentSendPolicy.Decision.Warn).code)
    }

    @Test
    fun bytes_that_are_not_a_pdf_are_unreadable_and_never_a_match() {
        val produced = "this is not a document".toByteArray(Charsets.UTF_8)
        val claim = claimFor(produced, 1, a4)

        val check = DocumentIdentity.verify(produced, claim)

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
    fun a_claim_about_the_count_alone_still_enforces_the_count() {
        // What the adapter makes when it hands over the source's own page objects: no independent statement
        // about the paper, so the count is the check.
        val produced = pdf("595 842", "595 842")
        val countOnly = ProducedDocument.of(2, emptyList(), produced)
        assertTrue(
            "expected Match, got ${DocumentIdentity.verify(produced, countOnly)}",
            DocumentIdentity.verify(produced, countOnly) is DocumentIdentity.Check.Match,
        )

        // A count-only claim is not a blanket pass: it still says how many pages the file must hold.
        val short = pdf("595 842")
        val claim = ProducedDocument.of(2, emptyList(), short)
        val check = DocumentIdentity.verify(short, claim)
        assertTrue("expected PagesMissing, got $check", check is DocumentIdentity.Check.PagesMissing)
        assertEquals(1, (check as DocumentIdentity.Check.PagesMissing).found)
        assertEquals(2, check.expected)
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
