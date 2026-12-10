package com.mtolba.printerhubpro

import com.mtolba.printerhubpro.printing.DocumentUnreadable
import com.mtolba.printerhubpro.printing.PrintRefused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 11.8: a reprint or a test page the app refused itself is said as a refusal, not as a failure. The
 * record was fixed first (11.7 and the submit path's catches stop writing a FAILED row), and this row is the
 * other half: the words. Fixing one does not fix the other.
 *
 * The refusal sentence carries no reason on purpose. The message on a refusal is a bare key, worded by the
 * screen that owns the word table, and a toast has no table behind it, so appending the message would put
 * "DOCUMENT_UNREADABLE" in front of the person. These tests assert the sentence says what happened and no key.
 *
 * Mutations that must turn this red: delete the `error.isAppRefusal()` branch and the refusal cases fall back
 * to the failure sentence; make isAppRefusal return false for DocumentUnreadable and the unreadable case
 * alone turns red; append the message to the refusal sentence again and the no-key assertions turn red.
 */
class Row11_8RefusedIsNotSaidAsFailureTest {

    private val refusedSentence = "رفضت إعادة الطباعة."

    @Test
    fun `a refusal is said as a refusal, with no key in the sentence`() {
        val refused = Result.failure<Unit>(PrintRefused(PrintRefused.PAPER_PREFLIGHT, "الطابعة بلا ورق"))

        val said = submissionToastText(refused, "تم إرسال إعادة الطباعة.", refusedSentence)

        assertEquals("the refusal lost its own sentence", refusedSentence, said)
        assertFalse("a refusal was said as a failure: $said", said.startsWith("فشل"))
        assertFalse("the refusal's key reached the person: $said", said.contains(PrintRefused.PAPER_PREFLIGHT))
        assertFalse("the refusal's message reached the person: $said", said.contains("الطابعة بلا ورق"))
    }

    @Test
    fun `an unreadable document is said as a refusal too, with no key in the sentence`() {
        val unreadable = Result.failure<Unit>(DocumentUnreadable())

        val said = submissionToastText(unreadable, "تم إرسال إعادة الطباعة.", refusedSentence)

        assertEquals("the unreadable document lost its own sentence", refusedSentence, said)
        assertFalse("the app's own failed read was said as a printer failure: $said", said.startsWith("فشل"))
        assertFalse("the key reached the person: $said", said.contains(DocumentUnreadable.KEY))
    }

    @Test
    fun `a real failure keeps the failure sentence and its reason`() {
        val failed = Result.failure<Unit>(IllegalStateException("socket closed"))

        val said = submissionToastText(failed, "تم إرسال إعادة الطباعة.", refusedSentence)

        assertTrue("a real failure lost its sentence: $said", said.startsWith("فشل:"))
        assertTrue("a real failure lost its reason: $said", said.contains("socket closed"))
    }

    @Test
    fun `a success still says it was sent`() {
        assertEquals(
            "تم إرسال إعادة الطباعة.",
            submissionToastText(Result.success(Unit), "تم إرسال إعادة الطباعة.", refusedSentence)
        )
    }
}
