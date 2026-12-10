package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.ErrorTelemetryState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterOnlineState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrinterAnswerTest {
    private fun facts(
        online: PrinterOnlineState = PrinterOnlineState.ONLINE,
        paper: PaperTelemetryState = PaperTelemetryState.READY,
        toner: ConsumableState = ConsumableState.OK,
        error: ErrorTelemetryState = ErrorTelemetryState.NONE
    ) = PrinterStatusSummary.StatusFacts(online, paper, toner, error)

    private val emptyGuide = PrintOptionsGuide.Guide(emptyList(), emptyList())

    private fun answer(q: String, f: PrinterStatusSummary.StatusFacts = facts(), g: PrintOptionsGuide.Guide = emptyGuide, rep: String = "", inf: String = "") =
        PrinterAnswer.compose(q, f, g, rep, inf)

    @Test fun unreportedInkIsNeverSaidToBeFine() {
        val a = answer("الحبر عامل إيه؟", facts(toner = ConsumableState.NOT_REPORTED))
        assertTrue(a.contains("ما بلّغتش"))
        assertFalse(a.contains("كويس"))
    }

    @Test fun unknownIsItsOwnWording() {
        val a = answer("how is the paper?", facts(paper = PaperTelemetryState.UNKNOWN))
        assertEquals("Paper: the app does not know.", a)
    }

    @Test fun noQuestionAnswerContainsADigit() {
        val q = listOf("what is the printer status?", "حالة الطابعة إيه؟", "is there an error?", "can it do duplex?")
        for (s in q) assertFalse(s, answer(s).any { it.isDigit() })
    }

    @Test fun offlineSaysTheOtherReadingsAreOld() {
        val a = answer("is it working?", facts(online = PrinterOnlineState.OFFLINE))
        assertTrue(a.startsWith("Connection: the printer is offline"))
        assertTrue(a.contains("last time it answered"))
    }

    @Test fun answersInTheLanguageOfTheQuestion() {
        assertTrue(PrinterAnswer.isArabic("الورق فاضي؟"))
        assertFalse(PrinterAnswer.isArabic("is the paper empty?"))
        assertTrue(answer("الورق جاهز؟", facts(paper = PaperTelemetryState.JAMMED)).contains("محشور"))
        assertTrue(answer("is the paper ok?", facts(paper = PaperTelemetryState.JAMMED)).contains("jammed"))
    }

    @Test fun askingAboutInkAnswersOnlyInk() {
        assertEquals("Ink/toner: low.", answer("is the ink low?", facts(toner = ConsumableState.LOW)))
    }

    @Test fun modelIsLabelledReportedOrEstimated() {
        assertEquals("Model (reported by the printer): X100", answer("what model is it?", rep = "X100", inf = "Y"))
        assertTrue(answer("what model is it?", inf = "Y").contains("estimate"))
        assertEquals("Model: the printer did not report it.", answer("what model is it?"))
    }

    @Test fun aModelWeCouldNotReadIsNotAModelThePrinterFailedToReport() {
        // §51.40: when the scan recorded which way the identity read ended, the answer says that. "The printer did
        // not report it" is a claim about the device, and it is false for a port that stayed silent, a refused
        // connection, a name that did not resolve, a reply that could not be read, or a request never sent.
        val a = PrinterAnswer.compose(
            "what model is it?", facts(), emptyGuide, "", "",
            identityNotRead = "لم يصل شيء على المنفذ 9100." to "Nothing came back on port 9100."
        )
        assertEquals("Model: Nothing came back on port 9100.", a)
        assertFalse("the printer did not fail to report anything - it did not answer", a.contains("did not report it"))
    }

    @Test fun capabilitiesListOnlyConfirmedValuesAndSayWhenNotReported() {
        val guide = PrintOptionsGuide.Guide(
            listOf(
                PrintOptionsGuide.Family(
                    PrintOptionsGuide.KEY_PAPER_SIZE,
                    listOf(
                        PrintOptionsGuide.Entry("A4", PrintOptionsGuide.State.UNCHANGED, "A4"),
                        PrintOptionsGuide.Entry("A5", PrintOptionsGuide.State.NOT_LISTED, "UNKNOWN")
                    )
                ),
                PrintOptionsGuide.Family(
                    PrintOptionsGuide.KEY_COLOR_MODE,
                    listOf(PrintOptionsGuide.Entry("COLOR", PrintOptionsGuide.State.NOT_REPORTED, "COLOR"))
                )
            ),
            emptyList()
        )
        val a = answer("does it support duplex or color or sizes", g = guide)
        assertTrue(a.contains("Paper sizes: A4"))
        assertFalse(a.contains("A5"))
        assertTrue(a.contains("Color modes: not reported by the printer."))
        assertTrue(a.contains("Duplex modes: not reported by the printer."))
    }

    @Test fun qualityQuestionNamesNoBestQuality() {
        val a = answer("إيه أفضل جودة للصور؟")
        assertTrue(a.contains("مش بيقدر يتأكد"))
        assertFalse(a.contains("HIGH"))
    }

    @Test fun jobQuestionAsksForTheMissingDetail() {
        assertEquals("Tell me how many copies you want.", PrinterAnswer.forJob("how many should I print?"))
        assertTrue(PrinterAnswer.forJob("أطبع كام نسخة؟").startsWith("قولّي"))
    }
}
