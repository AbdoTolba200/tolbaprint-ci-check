package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintRequestRouterTest {
    private class FakeModel(private val answer: SettingsChoice) : LocalTextProvider {
        var calls = 0
        override suspend fun interpret(request: LocalTextRequest): BrainResult.Settings {
            calls++
            return BrainResult.Settings(answer, BrainMeta(0.9f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST))
        }
    }

    private fun choice(
        size: PaperSize = PaperSize.A4,
        duplex: DuplexMode = DuplexMode.SIMPLEX,
        quality: PrintQuality = PrintQuality.NORMAL,
        copies: Int = 1
    ) = SettingsChoice(size, ColorMode.COLOR, duplex, quality, PaperSource.AUTO, copies)

    private fun request(text: String, current: SettingsChoice) = LocalTextRequest(
        printer = PrinterFacts(
            id = "p1", supportedPaperSources = "", supportedPaperSizes = "", supportedColorModes = "",
            supportedDuplexModes = "", supportedQualities = "",
            online = PrinterOnlineState.values().first(), paperIssue = false, lowToner = false,
            recommendedProtocol = PrinterProtocol.AUTO, readiness = -1
        ),
        doc = DocFacts(FileFormat.PDF, pageCount = 1, fileCount = 1),
        current = current,
        text = LocalText.request(text)
    )

    @Test fun settingsQuestionNeverProducesAProposal() {
        // The model answered this one with COLOR/HIGH. It must not even be asked.
        val model = FakeModel(choice(quality = PrintQuality.HIGH))
        val out = runBlocking { PrintRequestRouter.resolve(request("إيه أفضل جودة للصور؟", choice()), model) }
        assertTrue(out is RoutedOutcome.Question)
        assertFalse((out as RoutedOutcome.Question).aboutJobInHand)
        assertEquals(0, model.calls)
    }

    @Test fun questionCueWithoutQuestionMarkIsStillAQuestion() {
        val model = FakeModel(choice(quality = PrintQuality.HIGH))
        val out = runBlocking { PrintRequestRouter.resolve(request("what is the best quality for photos", choice()), model) }
        assertTrue(out is RoutedOutcome.Question)
        assertEquals(0, model.calls)
    }

    @Test fun questionAboutTheJobInHandIsMarkedAsSuch() {
        val out = runBlocking { PrintRequestRouter.resolve(request("أطبع كام نسخة؟", choice()), null) }
        assertEquals(RoutedOutcome.Question(aboutJobInHand = true), out)
    }

    @Test fun trailingQuestionTagOnACommandRoutesToQuestion() {
        val model = FakeModel(choice())
        val ar = runBlocking { PrintRequestRouter.resolve(request("اطبعها ألوان، صح؟", choice()), model) }
        val en = runBlocking { PrintRequestRouter.resolve(request("print it in color, right?", choice()), model) }
        assertTrue(ar is RoutedOutcome.Question)
        assertTrue(en is RoutedOutcome.Question)
        assertEquals(0, model.calls)
    }

    @Test fun copiesAreNeverInventedByTheModel() {
        val current = choice(size = PaperSize.LETTER)
        val model = FakeModel(choice(size = PaperSize.A4, copies = 3))
        val out = runBlocking { PrintRequestRouter.resolve(request("اطبع زي المرة اللي فاتت بس على A4", current), model) }
        assertTrue(out is RoutedOutcome.Proposal)
        assertEquals(1, (out as RoutedOutcome.Proposal).settings.suggestion.copies)
        assertEquals(PaperSize.A4, out.settings.suggestion.paperSize)
    }

    @Test fun fieldAlreadyAtRequestedValueIsANoOpWithNoModelCall() {
        val current = choice(size = PaperSize.A4)
        val model = FakeModel(choice(size = PaperSize.A4, copies = 3))
        val out = runBlocking { PrintRequestRouter.resolve(request("اطبع زي المرة اللي فاتت بس على A4", current), model) }
        assertEquals(RoutedOutcome.NoChange(current), out)
        assertEquals(0, model.calls)
    }

    @Test fun overridingAValueTheUserAlreadySetCarriesTheConfirmFlag() {
        val current = choice(duplex = DuplexMode.DUPLEX_LONG)
        val out = runBlocking { PrintRequestRouter.resolve(request("اطبع وجه واحد", current), null) }
        assertTrue(out is RoutedOutcome.Proposal)
        assertEquals(DuplexMode.SIMPLEX, (out as RoutedOutcome.Proposal).settings.suggestion.duplexMode)
        assertTrue(out.confirmBeforeApplying)
    }

    @Test fun typedCopiesStillWork() {
        val out = runBlocking { PrintRequestRouter.resolve(request("اطبع 3 نسخ", choice()), null) }
        assertEquals(3, (out as RoutedOutcome.Proposal).settings.suggestion.copies)
    }

    @Test fun chatterIsRefusedAndSettingsStay() {
        val current = choice()
        val model = FakeModel(choice(quality = PrintQuality.HIGH))
        val out = runBlocking { PrintRequestRouter.resolve(request("صباح الخير", current), model) }
        assertEquals(RoutedOutcome.Refused(current), out)
        assertEquals(0, model.calls)
    }

    @Test fun askFlagIsDroppedOutsideFamilyTwo() {
        assertFalse(PrintRequestRouter.sanitizeAsk(RequestFamily.COMMAND_NO_CHANGE, true))
        assertFalse(PrintRequestRouter.sanitizeAsk(RequestFamily.QUESTION, true))
        assertFalse(PrintRequestRouter.sanitizeAsk(RequestFamily.NEITHER, true))
        assertTrue(PrintRequestRouter.sanitizeAsk(RequestFamily.COMMAND_CHANGE, true))
    }
}
