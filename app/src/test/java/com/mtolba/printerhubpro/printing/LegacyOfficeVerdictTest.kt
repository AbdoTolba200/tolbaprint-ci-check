package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 8.31/8.32: the pre-send verdict stops promising text for a file the send path refuses.
 *
 * A .doc used to be classified as an ordinary Word document, so the screen said the Word note ("text
 * only") while OfficePrintPlan.route refused the same file (NO_EXTRACTOR_FOR_DOC) unless the printer
 * advertised application/msword. The two now agree: the label names the legacy format and the note says
 * the app cannot read it, that it prints only if the printer takes the format itself, and what to do
 * instead. The status stays PRINTABLE_TEXT_ONLY on purpose - UNSUPPORTED stops the flow in the bridge,
 * and a printer that accepts DOC bytes is a real route.
 *
 * A .doc name over a zip signature is a renamed modern document, so the bytes win and the ordinary
 * Word verdict stands.
 *
 * Written, not compiled, not run.
 */
class LegacyOfficeVerdictTest {

    private val zipHead = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
    private val wordNote = SourceFormatPolicy.noteFor(DocumentTypeRouter.Kind.WORD)

    @Test
    fun `a doc verdict names the legacy format and stops promising text`() {
        val verdict = SourceFormatPolicy.classify("report.doc", "application/msword")
        assertEquals(SourceFormatPolicy.Status.PRINTABLE_TEXT_ONLY, verdict.status)
        assertTrue("the label must name the legacy format, was: ${verdict.label}", verdict.label.contains("DOC"))
        assertTrue("the note must say the app cannot read it, was: ${verdict.note}", verdict.note.contains("لا يمكن قراءة"))
        assertNotEquals("a .doc must not carry the Word text promise", wordNote, verdict.note)
    }

    @Test
    fun `xls and ppt get the same honest verdict`() {
        listOf("budget.xls" to "XLS", "deck.ppt" to "PPT").forEach { (name, token) ->
            val verdict = SourceFormatPolicy.classify(name, "")
            assertEquals(name, SourceFormatPolicy.Status.PRINTABLE_TEXT_ONLY, verdict.status)
            assertTrue("$name label was: ${verdict.label}", verdict.label.contains(token))
            assertTrue("$name note was: ${verdict.note}", verdict.note.contains("لا يمكن قراءة"))
        }
    }

    @Test
    fun `the verdict still does not stop the flow`() {
        listOf("report.doc", "budget.xls", "deck.ppt").forEach { name ->
            assertNotEquals(name, SourceFormatPolicy.Status.UNSUPPORTED, SourceFormatPolicy.classify(name, "").status)
        }
    }

    @Test
    fun `a modern document keeps the ordinary verdict`() {
        val docx = SourceFormatPolicy.classify(
            "letter.docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        )
        assertEquals(DocumentTypeRouter.Kind.WORD.label, docx.label)
        assertEquals(wordNote, docx.note)
        // A .doc name over a modern package is a renamed document, not a legacy file.
        val renamed = SourceFormatPolicy.classify("letter.doc", "application/msword", zipHead)
        assertEquals(DocumentTypeRouter.Kind.WORD.label, renamed.label)
        assertEquals(wordNote, renamed.note)
    }

    @Test
    fun `the verdict and the send plan give the same answer about a doc`() {
        assertTrue(SourceFormatPolicy.classify("report.doc", "application/msword").note.contains("الطابعة"))
        assertTrue(
            OfficePrintPlan.route("report.doc", PrinterProtocol.IPP, true, emptyList())
                is OfficePrintPlan.Route.Refused
        )
        assertTrue(
            OfficePrintPlan.route("report.doc", PrinterProtocol.IPP, true, listOf("application/msword"))
                is OfficePrintPlan.Route.Native
        )
    }
}
