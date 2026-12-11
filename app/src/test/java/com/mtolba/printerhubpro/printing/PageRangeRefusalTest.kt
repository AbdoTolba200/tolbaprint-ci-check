package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.flutter.BridgeErrors
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The page-range refusal on the submit door speaks a code instead of a sentence, for every refusal the parse
 * can return.
 *
 * What this pins, and what it does not. It pins the parser's answer for each refusal (a code, plus the facts
 * its sentence is worded from), the shape the refusal leaves the door in (a JobSettingsRefused, which
 * BridgeErrors maps to JOB_SETTINGS_REFUSED, one of the codes the confirm screen words as "nothing was
 * sent"), and that the sentences are still written, because the preview door shows them in-line. It does not
 * pin the wording: that lives in the app's own table and is asserted in
 * flutter_ui/test/c2_page_range_refusal_wording_test.dart, which is where a person reads it.
 */
class PageRangeRefusalTest {

    @Test
    fun a_page_past_the_end_leaves_the_parser_as_a_code_with_the_facts_its_sentence_needs() {
        val parsed = PrintDocumentHelper.parsePageRange("5", 4)
        assertEquals(PageRangeRefusal.OUT_OF_DOCUMENT, parsed.code)
        assertEquals("4", parsed.params["pages"])
        assertEquals("5", parsed.params["requested"])
        assertTrue(parsed.pages.isEmpty())
        // The sentence stays for the door that shows it in-line: updatePageRange puts .error in
        // session.validationError and the preview screen displays it.
        assertNotNull(parsed.error)
    }

    @Test
    fun a_range_past_the_end_names_the_first_page_that_is_not_there() {
        val parsed = PrintDocumentHelper.parsePageRange("7-9", 4)
        assertEquals(PageRangeRefusal.OUT_OF_DOCUMENT, parsed.code)
        assertEquals("7", parsed.params["requested"])
        assertEquals("4", parsed.params["pages"])
    }

    @Test
    fun the_refusal_arrives_at_the_door_as_a_code_the_screen_knows() {
        val thrown = try {
            PageRangeRefusal.throwIfRefused(PrintDocumentHelper.parsePageRange("5", 4))
            fail("a page past the end must not pass the submit door")
            null
        } catch (e: JobSettingsRefused) {
            e
        }
        assertEquals("pageRange", thrown!!.field)
        assertEquals("PAGE_RANGE_OUT_OF_DOCUMENT", thrown.reason)
        assertEquals(BridgeErrors.JOB_SETTINGS_REFUSED, BridgeErrors.codeOf(thrown))
        assertEquals(
            mapOf("params" to mapOf("pages" to "4", "requested" to "5")),
            BridgeErrors.detailsOf(thrown)
        )
    }

    @Test
    fun a_range_inside_the_document_is_not_refused() {
        val parsed = PrintDocumentHelper.parsePageRange("1-3", 4)
        assertEquals("", parsed.code)
        assertNull(parsed.error)
        assertEquals(setOf(1, 2, 3), parsed.pages)
        PageRangeRefusal.throwIfRefused(parsed)
    }

    @Test
    fun every_refusal_the_parse_can_return_carries_its_own_code() {
        // The whole surface of this function in one table, so a branch that grows a sentence without a code is
        // a failing test and not a door that answers GENERIC again.
        val cases = listOf(
            Triple("5", 4, PageRangeRefusal.OUT_OF_DOCUMENT),
            Triple("x-y", 4, PageRangeRefusal.FORMAT_INVALID),
            Triple("1,foo", 4, PageRangeRefusal.PAGE_NOT_A_NUMBER),
            Triple(" , ", 4, PageRangeRefusal.NAMES_NO_PAGE),
            Triple("All", 0, PageRangeRefusal.DOCUMENT_PAGES_UNKNOWN)
        )
        for ((range, pages, code) in cases) {
            val parsed = PrintDocumentHelper.parsePageRange(range, pages)
            assertEquals("range $range of $pages", code, parsed.code)
            // The sentence is still written beside every code, for the preview door.
            if (code != PageRangeRefusal.DOCUMENT_PAGES_UNKNOWN) assertNotNull(parsed.error)
            try {
                PageRangeRefusal.throwIfRefused(parsed)
                fail("range $range of $pages must be refused at the submit door")
            } catch (e: JobSettingsRefused) {
                assertEquals("pageRange", e.field)
                assertEquals(code, e.reason)
            }
        }
    }

    @Test
    fun the_part_that_is_not_a_number_is_named_in_the_params() {
        val parsed = PrintDocumentHelper.parsePageRange("1,foo", 4)
        assertEquals(PageRangeRefusal.PAGE_NOT_A_NUMBER, parsed.code)
        assertEquals("foo", parsed.params["value"])
    }

    @Test
    fun a_document_whose_page_count_is_not_known_is_refused_as_the_app_not_knowing_it() {
        // The line this replaces was the English "Select at least one page before submit." A document the app
        // never counted is not a person who forgot to select a page, and the sentence has to say so.
        val parsed = PrintDocumentHelper.parsePageRange("All", 0)
        assertEquals(PageRangeRefusal.DOCUMENT_PAGES_UNKNOWN, parsed.code)
        assertNull(parsed.error)
        assertTrue(parsed.pages.isEmpty())
        val thrown = try {
            PageRangeRefusal.throwIfRefused(parsed)
            fail("a job with no known page count cannot be checked, so it cannot go out")
            null
        } catch (e: JobSettingsRefused) {
            e
        }
        assertEquals("PAGE_RANGE_DOCUMENT_PAGES_UNKNOWN", thrown!!.reason)
        assertEquals(BridgeErrors.JOB_SETTINGS_REFUSED, BridgeErrors.codeOf(thrown))
    }

    @Test
    fun a_refusal_that_arrives_with_no_code_is_still_refused() {
        // The guard under the mapping: nothing in the parse answers this way today, and the line exists
        // because the failure mode of passing it is a document on the paper.
        val codeLess = PrintDocumentHelper.PageRangeParseResult(emptySet(), "a sentence with no code")
        try {
            PageRangeRefusal.throwIfRefused(codeLess)
            fail("a code-less refusal must not pass the submit door")
        } catch (e: IllegalArgumentException) {
            assertEquals("a sentence with no code", e.message)
        }
    }

    @Test
    fun a_render_refusal_reaches_the_screen_as_its_own_code_and_not_as_generic() {
        // What makes the check on the confirm screen's road worth having: without this mapping the refusal
        // arrives as GENERIC and the screen words it as a job that may have printed.
        val refused = PrintRefused(
            DocumentSendPolicy.CODE_PAGES_MISSING,
            DocumentSendPolicy.sentence(DocumentIdentity.Check.PagesMissing(2, 4))
        )
        assertEquals("DOCUMENT_PAGES_MISSING", BridgeErrors.codeOf(refused))
        assertTrue(BridgeErrors.codeOf(refused) != BridgeErrors.GENERIC)
    }
}
