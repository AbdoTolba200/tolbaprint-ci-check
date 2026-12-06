package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 8.46: a format's note names what it loses, and is empty only for PDF and IMAGE.
 *
 * FormatClaimsTest checked the note of a Word file and that no WHOLE format carries a note. Nothing
 * checked the other direction: that every other kind has one. A new Kind, or a text-only kind whose
 * note drifted to "", passed everything before this.
 */
class Row8_46FormatNoteTest {

    private val keepsItsLook = setOf(DocumentTypeRouter.Kind.PDF, DocumentTypeRouter.Kind.IMAGE)

    /**
     * Fails at the `when` in SourceFormatPolicy.noteFor (SourceFormatPolicy.kt:49-70): the first
     * assertion if PDF or IMAGE gets a note, the second if any other kind (including MEDIA and UNKNOWN,
     * which no test read before) returns an empty string. Iterates Kind.values(), so a kind added
     * later is covered without editing this test.
     */
    @Test
    fun `the note is empty for PDF and IMAGE only and every other kind names its loss`() {
        val kinds = DocumentTypeRouter.Kind.values()
        assertTrue("expected more kinds than the two that keep their look", kinds.size > keepsItsLook.size)
        kinds.forEach { kind ->
            val note = SourceFormatPolicy.noteFor(kind)
            if (kind in keepsItsLook) {
                assertEquals("$kind keeps its look and needs no note", "", note)
            } else {
                assertTrue("$kind must say what it loses", note.isNotBlank())
            }
        }
    }

    /**
     * Fails at SourceFormatPolicy.classify (SourceFormatPolicy.kt:45) if the verdict stops carrying
     * the kind's note, so the user would not see the loss on a real file name.
     */
    @Test
    fun `a classified Word file carries the note its kind names`() {
        val verdict = SourceFormatPolicy.classify("report.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        assertEquals(DocumentTypeRouter.Kind.WORD.label, verdict.label)
        assertEquals(SourceFormatPolicy.noteFor(DocumentTypeRouter.Kind.WORD), verdict.note)
        assertTrue(verdict.note.isNotBlank())
    }
}
