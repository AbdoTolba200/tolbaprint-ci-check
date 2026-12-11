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
 * C2: the page-range refusal on the submit door speaks a code instead of a sentence.
 *
 * What this pins, and what it does not. It pins the parser's answer (a code plus the two facts the
 * sentence is worded from), the shape the refusal leaves the door in (a JobSettingsRefused, which
 * BridgeErrors maps to JOB_SETTINGS_REFUSED, one of the codes the confirm screen words as "nothing was
 * sent"), and that the refusals without a code still leave as their sentence so nothing else on this
 * door changed. It does not pin the wording: that lives in the app's own table and is asserted in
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
    fun the_refusals_that_have_no_code_yet_still_leave_as_their_sentence() {
        val parsed = PrintDocumentHelper.parsePageRange("x-y", 4)
        assertEquals("", parsed.code)
        assertNotNull(parsed.error)
        try {
            PageRangeRefusal.throwIfRefused(parsed)
            fail("a malformed range must still be refused at this door")
        } catch (e: IllegalArgumentException) {
            assertEquals(parsed.error, e.message)
        }
    }
}
