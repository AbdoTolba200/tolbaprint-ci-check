package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTextTest {
    private fun req(text: String, printer: PrinterFacts = facts(), ocr: String? = null, current: SettingsChoice = BASE) =
        LocalTextRequest(printer, DocFacts(FileFormat.PDF, 3, 1), current, LocalText.request(text), ocr?.let { LocalText.ocr(it) })

    private fun read(text: String, current: SettingsChoice = BASE) = RulesTextInterpreter.interpret(req(text, current = current))

    @Test fun egyptianArabicColorAndDuplex() {
        val r = read("عايز أطبعه بالألوان على الوجهين")
        assertEquals(ColorMode.COLOR, r.suggestion.colorMode)
        assertEquals(DuplexMode.DUPLEX_LONG, r.suggestion.duplexMode)
        assertEquals(ReasonKey.FROM_REQUEST, r.meta.reason)
    }

    @Test fun egyptianWashWDahrMeansDuplex() {
        assertEquals(DuplexMode.DUPLEX_LONG, read("اطبع وش وضهر").suggestion.duplexMode)
    }

    @Test fun blackAndWhiteWithDiacriticsAndVariants() {
        assertEquals(ColorMode.MONO, read("أبيضٌ وأسودٌ", BASE.copy(colorMode = ColorMode.COLOR)).suggestion.colorMode)
        assertEquals(ColorMode.MONO, read("ابيض واسود", BASE.copy(colorMode = ColorMode.COLOR)).suggestion.colorMode)
        assertEquals(ColorMode.MONO, read("print in black and white", BASE.copy(colorMode = ColorMode.COLOR)).suggestion.colorMode)
    }

    @Test fun negationFlipsColor() {
        assertEquals(ColorMode.MONO, read("من غير ألوان", BASE.copy(colorMode = ColorMode.COLOR)).suggestion.colorMode)
        assertEquals(ColorMode.MONO, read("مش عايز الوان", BASE.copy(colorMode = ColorMode.COLOR)).suggestion.colorMode)
        assertEquals(ColorMode.MONO, read("no color please", BASE.copy(colorMode = ColorMode.COLOR)).suggestion.colorMode)
        assertEquals(ColorMode.COLOR, read("color please").suggestion.colorMode)
    }

    @Test fun contradictoryColorRequestChangesNothing() {
        val r = read("ابيض واسود وبالالوان")
        assertEquals(ColorMode.MONO, r.suggestion.colorMode) // current stays
        assertEquals(0f, r.meta.confidence, 0f)
    }

    @Test fun qualitySizeAndTrayAndArabicDigits() {
        val r = read("جودة عالية ورق A5 من الدرج ٢")
        assertEquals(PrintQuality.HIGH, r.suggestion.quality)
        assertEquals(PaperSize.A5, r.suggestion.paperSize)
        assertEquals(PaperSource.TRAY2, r.suggestion.paperSource)
        assertEquals(PrintQuality.DRAFT, read("مسودة").suggestion.quality)
    }

    @Test fun singleSidedAndNotDuplex() {
        val d = BASE.copy(duplexMode = DuplexMode.DUPLEX_LONG)
        assertEquals(DuplexMode.SIMPLEX, read("وجه واحد", d).suggestion.duplexMode)
        assertEquals(DuplexMode.SIMPLEX, read("مش على الوجهين", d).suggestion.duplexMode)
    }

    @Test fun unrelatedTextOrBlankChangesNothing() {
        val r = read("اهلا يا باشا")
        assertEquals(BASE, r.suggestion)
        assertEquals(0f, r.meta.confidence, 0f)
        assertEquals(BASE, (runBlocking { router().routeTextOrAsk(req("   ")) } as BrainResult.Settings).suggestion)
    }

    @Test fun ocrSnippetIsIgnoredByRules() {
        val r = RulesTextInterpreter.interpret(req("اهلا", ocr = "بالألوان على الوجهين"))
        assertEquals(BASE, r.suggestion)
    }

    @Test fun textIsNeverPrintedOrComparedByContent() {
        val secret = "رقم البطاقة 4111111111111111"
        val r = req(secret, ocr = "ID 29901011234567")
        assertFalse(r.toString().contains("4111"))
        assertFalse(r.text.toString().contains("4111"))
        assertFalse(r.ocrSnippet.toString().contains("2990"))
        assertFalse(LocalText.request("x") == LocalText.request("x"))
        assertEquals(LocalText.MAX_REQUEST_CHARS, LocalText.request("a".repeat(5000)).read().length)
        assertEquals(LocalText.MAX_OCR_CHARS, LocalText.ocr("a".repeat(5000)).read().length)
    }

    @Test fun localTextRequestCanNotBeACloudOrBrainRequest() {
        assertFalse(BrainRequest::class.java.isAssignableFrom(LocalTextRequest::class.java))
        assertFalse(BrainResult::class.java.isAssignableFrom(LocalTextRequest::class.java))
        // The text-free request the gate sees has no text field at all.
        val names = BrainRequest.SuggestSettings::class.java.declaredFields.map { it.type.name }
        assertFalse(names.any { it == "java.lang.String" || it.endsWith("LocalText") })
    }

    // ---- router ----
    private val consent = FakeConsent(true)
    private val memory = FakeMemory()
    private val env = FakeEnv()
    private fun router(
        localText: LocalTextProvider? = null,
        cloud: DecisionProvider? = null,
        gate: SuggestionGate = PASS_ALL
    ) = BrainRouter(RulesProvider(), null, cloud, gate, consent, memory, env, Budgets(300, 300, 1000), localText = localText)

    private fun lt(source: BrainSource = BrainSource.LOCAL_MODEL, conf: Float = 0.7f, color: ColorMode = ColorMode.COLOR, delayMs: Long = 0) =
        object : LocalTextProvider {
            var calls = 0
            override suspend fun interpret(request: LocalTextRequest): BrainResult.Settings? {
                calls++
                if (delayMs > 0) delay(delayMs)
                return BrainResult.Settings(BASE.copy(colorMode = color), BrainMeta(conf, source, ReasonKey.FROM_REQUEST))
            }
        }

    @Test fun cloudIsNeverCalledForTextEvenWhenAllowedAndNothingIsStored() {
        val cloud = FakeProvider(BrainSource.CLOUD) { settings(BrainSource.CLOUD, 1f) }
        val model = lt(conf = 0.6f)
        val out = runBlocking { router(model, cloud).routeTextOrAsk(req("غريب غامض")) } as BrainResult.Settings
        assertEquals(0, cloud.calls)
        assertEquals(1, model.calls)
        assertEquals(BrainSource.LOCAL_MODEL, out.meta.source)
        assertEquals(0, memory.exampleCalls)
        assertTrue(memory.recorded.isEmpty())
    }

    @Test fun confidentRulesSkipTheModel() {
        val model = lt()
        val out = runBlocking { router(model).routeTextOrAsk(req("بالألوان")) } as BrainResult.Settings
        assertEquals(0, model.calls)
        assertEquals(BrainSource.RULES, out.meta.source)
        assertEquals(ColorMode.COLOR, out.suggestion.colorMode)
    }

    @Test fun modelAnswerGoesThroughTheGate() {
        val monoPrinter = facts(colors = "MONO")
        val gate = PresetGate { it }
        val out = runBlocking { router(lt(), gate = gate).routeTextOrAsk(req("حاجة غريبة", printer = monoPrinter)) } as BrainResult.Settings
        assertEquals(ColorMode.MONO, out.suggestion.colorMode)
        assertEquals(ReasonKey.PRINTER_LIMITS, out.meta.reason)
    }

    @Test fun timeoutSpoofedSourceAndAbsentModelFallBackToNoChange() {
        val slow = runBlocking { router(lt(delayMs = 5_000)).routeTextOrAsk(req("حاجة غريبة")) } as BrainResult.Settings
        assertEquals(BASE, slow.suggestion)
        val spoof = runBlocking { router(lt(source = BrainSource.RULES)).routeTextOrAsk(req("حاجة غريبة")) } as BrainResult.Settings
        assertEquals(BASE, spoof.suggestion)
        val none = runBlocking { router(null).routeTextOrAsk(req("حاجة غريبة")) } as BrainResult.Settings
        assertEquals(BASE, none.suggestion)
        env.localReady = false
        val notReady = lt()
        runBlocking { router(notReady).routeTextOrAsk(req("حاجة غريبة")) }
        assertEquals(0, notReady.calls)
        env.localReady = true
    }
}

class LocalTextCopiesTest {
    private fun read(text: String, current: SettingsChoice = BASE) = RulesTextInterpreter.interpret(
        LocalTextRequest(facts(), DocFacts(FileFormat.PDF, 3, 1), current, LocalText.request(text))
    )

    @Test fun copiesInArabicEgyptianAndEnglish() {
        assertEquals(3, read("اطبع ٣ نسخ").suggestion.copies)
        assertEquals(2, read("نسختين لو سمحت").suggestion.copies)
        assertEquals(5, read("5 copies").suggestion.copies)
        assertEquals(4, read("عايز نسخ 4").suggestion.copies)
        assertEquals(1, read("نسخة واحدة", BASE.copy(copies = 3)).suggestion.copies)
    }

    @Test fun absurdOrMissingCopiesKeepTheCurrentValue() {
        assertEquals(2, read("500 copies", BASE.copy(copies = 2)).suggestion.copies)
        assertEquals(2, read("بالألوان", BASE.copy(copies = 2)).suggestion.copies)
    }

    @Test fun historyAndDefaultsNeverChangeCopies() {
        val out = kotlinx.coroutines.runBlocking {
            RulesProvider().decide(suggest(current = BASE.copy(copies = 7), pages = 12))
        } as BrainResult.Settings
        assertEquals(7, out.suggestion.copies)
    }

    @Test fun gateFallsBackWhenCopiesAreNotHonoredOrOutOfRange() {
        val req = suggest(current = BASE.copy(copies = 1))
        val res = BrainResult.Settings(BASE.copy(copies = 3), BrainMeta(0.9f, BrainSource.LOCAL_MODEL, ReasonKey.RULE))
        val framework = PresetGate { p -> p.copy(copies = 1) }
        assertEquals(1, (framework.validate(req, res) as BrainResult.Settings).suggestion.copies)
        val absurd = BrainResult.Settings(BASE.copy(copies = 9999), BrainMeta(0.9f, BrainSource.LOCAL_MODEL, ReasonKey.RULE))
        assertEquals(1, (PresetGate { it }.validate(req, absurd) as BrainResult.Settings).suggestion.copies)
        assertEquals(3, (PresetGate { it }.validate(req, res) as BrainResult.Settings).suggestion.copies)
    }
}

class LocalTextRulesRegressionTest {
    private val opposite = BASE.copy(colorMode = ColorMode.COLOR, duplexMode = DuplexMode.DUPLEX_LONG, quality = PrintQuality.HIGH)

    private fun read(text: String, current: SettingsChoice = BASE) = RulesTextInterpreter.interpret(
        LocalTextRequest(facts(), DocFacts(FileFormat.PDF, 3, 1), current, LocalText.request(text))
    )

    /** Read from two different starting drafts so a result that merely keeps the old value cannot pass. */
    private fun both(text: String) = listOf(BASE, opposite).map { read(text, it).suggestion }

    @Test fun blackAndWhiteWithDefiniteArticleIsMono() {
        for (t in listOf("اطبعها بالأبيض والأسود", "اطبع الصورة بالأبيض والأسود", "بالأسود والأبيض")) {
            both(t).forEach { assertEquals(t, ColorMode.MONO, it.colorMode) }
        }
    }

    @Test fun donAndLaysaAreNegators() {
        both("اطبع دون ألوان").forEach { assertEquals(ColorMode.MONO, it.colorMode) }
        both("اطبع ليس على وجهين").forEach { assertEquals(DuplexMode.SIMPLEX, it.duplexMode) }
        both("مش على وجهين").forEach { assertEquals(DuplexMode.SIMPLEX, it.duplexMode) }
    }

    @Test fun negationDoesNotReachTheNextSetting() {
        both("no color, two sided").forEach {
            assertEquals(ColorMode.MONO, it.colorMode)
            assertEquals(DuplexMode.DUPLEX_LONG, it.duplexMode)
        }
        both("no duplex, color").forEach {
            assertEquals(DuplexMode.SIMPLEX, it.duplexMode)
            assertEquals(ColorMode.COLOR, it.colorMode)
        }
        both("بدون ألوان وعلى وجهين").forEach {
            assertEquals(ColorMode.MONO, it.colorMode)
            assertEquals(DuplexMode.DUPLEX_LONG, it.duplexMode)
        }
    }

    @Test fun paperSizeDigitIsNotACopyCount() {
        val r = read("A5 نسخة واحدة", BASE.copy(copies = 3))
        assertEquals(PaperSize.A5, r.suggestion.paperSize)
        assertEquals(1, r.suggestion.copies)
        assertEquals(3, read("A4 نسخ 3", BASE.copy(copies = 1)).suggestion.copies)
        assertEquals(2, read("a4 2 copies", BASE.copy(copies = 1)).suggestion.copies)
        // No stated count at all: keep the current value, never the digit from the paper size.
        assertEquals(4, read("اطبع A5", BASE.copy(copies = 4)).suggestion.copies)
    }

    @Test fun saveInkOnAPhotoIsDraftNotHigh() {
        for (t in listOf("وفر الحبر في الصورة", "اطبع الصورة وفر الحبر", "print the photo, save ink")) {
            both(t).forEach { assertEquals(t, PrintQuality.DRAFT, it.quality) }
        }
    }

    @Test fun photoAloneStillGetsHighQualityAndColor() {
        val r = read("اطبع الصورة")
        assertEquals(PrintQuality.HIGH, r.suggestion.quality)
        assertEquals(ColorMode.COLOR, r.suggestion.colorMode)
    }

    @Test fun unknownTextAbstains() {
        assertEquals(0f, read("اهلا يا باشا").meta.confidence)
        assertEquals(0f, read("").meta.confidence)
    }
}
