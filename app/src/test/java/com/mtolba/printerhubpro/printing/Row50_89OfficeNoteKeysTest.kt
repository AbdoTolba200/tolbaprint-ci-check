package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.89: the Office note crosses to the app as a key plus the values its sentence needs, never as a
 * sentence, because the app speaks Arabic and English and only the screen knows which one is on.
 *
 * The key is a stable identifier and never carries the file type: the extension travels in params, so one
 * sentence in the screen's table serves every format and nothing has to split on an underscore. Null is
 * the only way to say "no key" - never an empty string, never a placeholder.
 */
class Row50_89OfficeNoteKeysTest {

    private val pdf = listOf("application/pdf")

    private fun containsArabic(text: String): Boolean = text.any { it in '\u0600'..'\u06FF' }

    private fun assertKey(value: String) {
        assertTrue("not a key: $value", Regex("[A-Z0-9_]+").matches(value))
        assertFalse("a sentence reached the payload: $value", containsArabic(value))
        assertFalse("the key carries a file type: $value", Regex("_[A-Z]{2,5}$").matches(value) && !value.endsWith("_ASK"))
    }

    @Test
    fun `a file that is not an office file has no note and no key`() {
        val route = OfficePrintPlan.route("photo.jpg", PrinterProtocol.RAW, true, pdf)
        assertEquals("", OfficePrintPlan.noteFor(route))
        assertNull(OfficePrintPlan.noteKeyFor(route))
    }

    @Test
    fun `the native route is one key and needs no value`() {
        val route = OfficePrintPlan.route(
            "report.docx",
            PrinterProtocol.IPP,
            true,
            listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        )
        val key = OfficePrintPlan.noteKeyFor(route)
        assertEquals("OFFICE_NOTE_NATIVE", key?.key)
        assertTrue(key!!.params.isEmpty())
        assertKey(key.key)
    }

    @Test
    fun `the text route is one key, and asking first is its own key`() {
        val asking = OfficePrintPlan.noteKeyFor(OfficePrintPlan.route("report.docx", PrinterProtocol.RAW, true, pdf))
        assertEquals("OFFICE_NOTE_TEXT_ASK", asking?.key)
        assertKey(asking!!.key)

        val allowed = OfficePrintPlan.noteKeyFor(
            OfficePrintPlan.route("report.docx", PrinterProtocol.RAW, true, pdf, OfficePrintPlan.FallbackPolicy.SEND_TEXT)
        )
        assertEquals("OFFICE_NOTE_TEXT", allowed?.key)
        assertKey(allowed!!.key)
    }

    @Test
    fun `a refusal is a key with the extension as its value, never the extension inside the key`() {
        val noExtractor = OfficePrintPlan.route("old.doc", PrinterProtocol.RAW, true, pdf)
        val key = OfficePrintPlan.noteKeyFor(noExtractor)
        assertEquals("OFFICE_NOTE_NO_EXTRACTOR", key?.key)
        assertEquals("DOC", key?.params?.get("ext"))
        assertKey(key!!.key)

        val policy = OfficePrintPlan.route(
            "report.docx",
            PrinterProtocol.RAW,
            true,
            pdf,
            OfficePrintPlan.FallbackPolicy.REFUSE
        )
        val policyKey = OfficePrintPlan.noteKeyFor(policy)
        assertEquals("OFFICE_NOTE_POLICY_REFUSES_TEXT", policyKey?.key)
        assertEquals("DOCX", policyKey?.params?.get("ext"))
        assertKey(policyKey!!.key)
    }

    @Test
    fun `a refusal the send path builds carries the same keys`() {
        val unanswered = OfficePrintPlan.prepare(
            "report.docx",
            ByteArray(0),
            PrinterProtocol.RAW,
            true,
            pdf,
            OfficePrintPlan.FallbackPolicy.ASK,
            textApproved = false
        )
        assertEquals("OFFICE_NOTE_TEXT_NOT_APPROVED", OfficePrintPlan.noteKeyFor(unanswered)?.key)
        assertEquals("DOCX", OfficePrintPlan.noteKeyFor(unanswered)?.params?.get("ext"))

        val empty = OfficePrintPlan.prepare(
            "sheet.docx",
            ByteArray(0),
            PrinterProtocol.RAW,
            true,
            pdf,
            OfficePrintPlan.FallbackPolicy.SEND_TEXT,
            textApproved = true
        )
        assertEquals("OFFICE_NOTE_NO_TEXT", OfficePrintPlan.noteKeyFor(empty)?.key)
        assertEquals("DOCX", OfficePrintPlan.noteKeyFor(empty)?.params?.get("ext"))

        val refused = OfficePrintPlan.prepare(
            "old.doc",
            ByteArray(0),
            PrinterProtocol.RAW,
            true,
            pdf
        )
        assertEquals("OFFICE_NOTE_NO_EXTRACTOR", OfficePrintPlan.noteKeyFor(refused)?.key)
        assertEquals("DOC", OfficePrintPlan.noteKeyFor(refused)?.params?.get("ext"))
    }

    @Test
    fun `a refusal built without a key answers null, never an empty string or a placeholder`() {
        val bare = OfficePrintPlan.Route.Refused("SOMETHING_ELSE", "a sentence")
        assertNull(OfficePrintPlan.noteKeyFor(bare))
        assertNull(OfficePrintPlan.noteKeyFor(OfficePrintPlan.Plan.Refused("SOMETHING_ELSE", "a sentence")))
    }

    @Test
    fun `the key and the sentence come from one route, so they cannot disagree`() {
        val routes = listOf(
            OfficePrintPlan.route("report.docx", PrinterProtocol.RAW, true, pdf),
            OfficePrintPlan.route("old.doc", PrinterProtocol.RAW, true, pdf),
            OfficePrintPlan.route("sheet.xlsx", PrinterProtocol.RAW, true, pdf, OfficePrintPlan.FallbackPolicy.REFUSE)
        )
        routes.forEach { route ->
            val sentence = OfficePrintPlan.noteFor(route)
            val key = OfficePrintPlan.noteKeyFor(route)
            assertTrue("a note without a key: $sentence", sentence.isNotEmpty() && key != null)
            assertKey(key!!.key)
            key.params.values.forEach { value ->
                assertFalse("a sentence reached the payload: $value", containsArabic(value))
            }
        }
    }
}
