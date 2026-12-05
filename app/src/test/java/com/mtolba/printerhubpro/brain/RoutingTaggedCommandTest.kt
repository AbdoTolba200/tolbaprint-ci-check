package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.ErrorTelemetryState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterOnlineState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A question that carries a print command ("اطبعها ألوان، صح؟") classifies as a question, and that is
 * right: it must never produce a settings proposal. The answer shape is what was wrong - the reply
 * came back as a capability listing or the printer overview, which answers a different question. It
 * now answers the command it carries, and every other question keeps the answer it had.
 *
 * Assertions are on shape, not on the exact sentence: a command-shaped reply names the field it asks
 * for, a reply that would change nothing names no field and asks nothing back, and the clarifying
 * reply asks. The wording itself can be rewritten without breaking these.
 */
class RoutingTaggedCommandTest {
    private fun request(text: String, current: SettingsChoice = BASE): LocalTextRequest {
        val s = suggest(format = FileFormat.PDF)
        return LocalTextRequest(s.printer, s.doc, current, LocalText.request(text))
    }

    private val status = PrinterStatusSummary.StatusFacts(
        PrinterOnlineState.ONLINE,
        PaperTelemetryState.READY,
        ConsumableState.OK,
        ErrorTelemetryState.NONE
    )
    private val guide = PrintOptionsGuide.Guide(emptyList(), emptyList())

    @Test fun aTaggedCommandStaysAQuestionAndIsAnsweredAsACommand() {
        val r = request("اطبعها ألوان، صح؟")
        assertEquals(RequestFamily.QUESTION, PrintRequestRouter.classify(r))
        assertEquals(QuestionShape.COMMAND, PrintRequestRouter.questionShape(r))
        // The shape this sentence used to get from the question path: the capability listing, because
        // the words name a setting, and never a line about the command itself.
        val oldShape = PrinterAnswer.compose("اطبعها ألوان، صح؟", status, guide, "", "")
        assertTrue(oldShape.contains("المقاسات"))
        assertFalse(oldShape.contains("أمر"))
        val reply = PrinterAnswer.forCommand(r)
        assertTrue(reply.contains("أمر"))
        assertTrue(reply.contains("الألوان"))
        assertFalse(reply.contains("المقاسات"))
        assertFalse(reply.contains("الاتصال"))
        assertFalse(reply.any { it.isDigit() })
    }

    @Test fun aTaggedCommandThatNamesNoSettingAsksInsteadOfDescribing() {
        val r = request("اطبعها، صح؟")
        assertEquals(QuestionShape.COMMAND, PrintRequestRouter.questionShape(r))
        val reply = PrinterAnswer.forCommand(r).trimEnd()
        assertTrue(reply.endsWith("؟"))
        assertFalse(reply.contains("الاتصال"))
        assertFalse(reply.contains("المقاسات"))
    }

    @Test fun theJobInHandQuestionStillAsksForTheCopies() {
        // "أطبع كام نسخة؟" carries a print verb, and it must stay the job-in-hand shape, not a command.
        val r = request("أطبع كام نسخة؟")
        assertEquals(QuestionShape.JOB, PrintRequestRouter.questionShape(r))
        assertTrue(PrinterAnswer.forJob(r.text.read()).contains("عدد النسخ"))
    }

    @Test fun aPlainQuestionStillGetsTheNormalAnswer() {
        val r = request("إيه حالة الطابعة؟")
        assertEquals(QuestionShape.OTHER, PrintRequestRouter.questionShape(r))
        assertTrue(PrinterAnswer.compose("إيه حالة الطابعة؟", status, guide, "", "").contains("الاتصال"))
    }

    @Test fun aQuestionOnADesireWordIsNotACommand() {
        // "I want to know what the best quality is" is a question about the printer, not a command.
        val r = request("عايز أعرف إيه أفضل جودة للصور؟")
        assertEquals(QuestionShape.OTHER, PrintRequestRouter.questionShape(r))
    }

    @Test fun aTaggedCommandForWhatIsAlreadySetNamesNoFieldAndAsksNothing() {
        val r = request("اطبعها ألوان، صح؟", BASE.copy(colorMode = ColorMode.COLOR))
        assertEquals(QuestionShape.COMMAND, PrintRequestRouter.questionShape(r))
        val reply = PrinterAnswer.forCommand(r).trimEnd()
        assertFalse(reply.contains("الألوان"))
        assertFalse(reply.endsWith("؟"))
        assertFalse(reply.any { it.isDigit() })
    }

    @Test fun anEnglishTaggedCommandIsNotMistakenForTheCopiesQuestion() {
        val r = request("print it in color, ok?")
        assertEquals(QuestionShape.COMMAND, PrintRequestRouter.questionShape(r))
        val reply = PrinterAnswer.forCommand(r)
        assertTrue(reply.contains("color"))
        assertFalse(reply.any { it.isDigit() })
    }
}
