package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextRequestReaderTest {
    @Test fun draftKeepsKnownValuesAndFallsBackOnTheRest() {
        val draft = TextRequestReader.draftOf(
            mapOf(
                "paperSize" to "A5",
                "colorMode" to " color ",
                "duplexMode" to "NOT_A_MODE",
                "quality" to "",
                "copies" to "3"
            ),
            BASE
        )
        assertEquals(PaperSize.A5, draft.paperSize)
        assertEquals(ColorMode.COLOR, draft.colorMode)
        assertEquals(DuplexMode.SIMPLEX, draft.duplexMode)
        assertEquals(PrintQuality.NORMAL, draft.quality)
        assertEquals(PaperSource.AUTO, draft.paperSource)
        assertEquals(3, draft.copies)
    }

    @Test fun draftRejectsCopiesOutOfRange() {
        assertEquals(1, TextRequestReader.draftOf(mapOf("copies" to "0"), BASE).copies)
        assertEquals(1, TextRequestReader.draftOf(mapOf("copies" to "100"), BASE).copies)
        assertEquals(1, TextRequestReader.draftOf(mapOf("copies" to "many"), BASE).copies)
        assertEquals(99, TextRequestReader.draftOf(mapOf("copies" to "99"), BASE).copies)
    }

    @Test fun nullOrEmptyDraftIsTheFallback() {
        assertEquals(BASE, TextRequestReader.draftOf(null, BASE))
        assertEquals(BASE, TextRequestReader.draftOf(emptyMap(), BASE))
    }

    @Test fun onlyChangedFieldsAreReturned() {
        val next = BASE.copy(colorMode = ColorMode.COLOR, copies = 2)
        assertEquals(mapOf("colorMode" to "COLOR", "copies" to "2"), TextRequestReader.changedValues(BASE, next))
        assertTrue(TextRequestReader.changedValues(BASE, BASE).isEmpty())
    }

    @Test fun everyAnswerKeyIsADraftKey() {
        val next = SettingsChoice(PaperSize.LEGAL, ColorMode.COLOR, DuplexMode.DUPLEX_SHORT, PrintQuality.DRAFT, PaperSource.TRAY1, 4)
        val changed = TextRequestReader.changedValues(BASE, next)
        assertEquals(6, changed.size)
        assertTrue(TextRequestReader.KEYS.containsAll(changed.keys))
    }

    @Test fun typedRequestIsReadOnDeviceWithNoModelAndNoNetwork() = runBlocking {
        val router = BrainRouter(
            rules = RulesProvider(),
            local = null,
            cloud = null,
            gate = PASS_ALL,
            consent = FakeConsent(allowed = false),
            memory = FakeMemory(),
            env = FakeEnv(network = false, localReady = false)
        )
        val draft = BASE.copy(colorMode = ColorMode.COLOR)
        val request = TextRequestReader.request(
            facts(),
            DocFacts(FileFormat.PDF, 3, 1),
            draft,
            "اطبع ٣ نسخ ابيض واسود على الوجهين"
        )
        val result = router.routeTextOrAsk(request, PASS_ALL) as BrainResult.Settings
        val changed = TextRequestReader.changedValues(draft, result.suggestion)
        assertEquals("MONO", changed["colorMode"])
        assertEquals("DUPLEX_LONG", changed["duplexMode"])
        assertEquals("3", changed["copies"])
        assertEquals(ReasonKey.FROM_REQUEST, result.meta.reason)
    }

    @Test fun blankRequestChangesNothing() = runBlocking {
        val router = BrainRouter(
            rules = RulesProvider(),
            local = null,
            cloud = null,
            gate = PASS_ALL,
            consent = FakeConsent(allowed = false),
            memory = FakeMemory(),
            env = FakeEnv(network = false, localReady = false)
        )
        val request = TextRequestReader.request(facts(), DocFacts(FileFormat.PDF, 1, 1), BASE, "   ")
        val result = router.routeTextOrAsk(request, PASS_ALL) as BrainResult.Settings
        assertTrue(TextRequestReader.changedValues(BASE, result.suggestion).isEmpty())
        assertEquals(0f, result.meta.confidence, 0f)
    }

    @Test fun requestTextIsCappedAndNeverPrinted() {
        val long = "a".repeat(LocalText.MAX_REQUEST_CHARS + 50)
        val request = TextRequestReader.request(facts(), DocFacts(FileFormat.PDF, 1, 1), BASE, long)
        assertEquals(LocalText.MAX_REQUEST_CHARS, request.text.read().length)
        assertEquals("LocalTextRequest(redacted)", request.toString())
        assertEquals("LocalText(redacted)", request.text.toString())
    }
}
