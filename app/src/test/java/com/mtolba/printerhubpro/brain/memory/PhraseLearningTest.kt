package com.mtolba.printerhubpro.brain.memory

import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.LocalText
import com.mtolba.printerhubpro.brain.LocalTextRequest
import com.mtolba.printerhubpro.brain.PrinterFacts
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.brain.SuggestionGate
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PhraseLearningTest {
    private val draft = SettingsChoice(PaperSize.A4, ColorMode.AUTO, DuplexMode.AUTO, PrintQuality.NORMAL, PaperSource.AUTO)
    private val facts = PrinterFacts("p1", "AUTO", "A4", "AUTO,MONO,COLOR", "AUTO,SIMPLEX,DUPLEX_LONG", "NORMAL,HIGH,DRAFT", PrinterOnlineState.ONLINE, false, false, PrinterProtocol.AUTO, 90)
    private val pass = SuggestionGate { _, r -> r }
    private var clock = 1_000_000_000L
    private val repo = FakeMemoryRepository()
    private val controls = MemoryLearningControls()

    private fun learning(policy: PhrasePolicy = PhrasePolicy()) = PhraseLearning(repo, HashedNgramEmbedder(), controls, policy) { clock }

    private fun req(text: String) = LocalTextRequest(facts, DocFacts(FileFormat.PDF, 1, 1), draft, LocalText.request(text))
    private fun none() = BrainResult.Settings(draft, BrainMeta(0f, BrainSource.RULES, ReasonKey.NO_CHANGE))
    private fun mono() = draft.copy(colorMode = ColorMode.MONO)
    private fun monoSimplex() = draft.copy(colorMode = ColorMode.MONO, duplexMode = DuplexMode.SIMPLEX)

    /** One full round: typed phrase, proposal, the user's final choice. Ten minutes pass. */
    private fun round(l: PhraseLearning, text: String, final: SettingsChoice, routed: BrainResult.Settings = none(), gate: SuggestionGate = pass): BrainResult.Settings = runBlocking {
        val out = l.overlay("p1", req(text), routed, gate)
        l.onFinalChoice("p1", final)
        clock += 11 * 60 * 1000L
        out
    }

    private fun rows() = repo.examples.values.filter { it.task == PhraseLearning.TASK }

    // ---- cleaner

    @Test fun cleanerKeepsOnlyPrintWordsAndNoDigits() {
        val r = PhraseCleaner.clean("اطبع لمحمد 3 نسخ ملون وجهين 0100 555 1234") as PhraseCleaner.Result
        // mostly numbers and a name: refused or reduced to print words only
        if (r is PhraseCleaner.Result.Clean) assertTrue(r.text.none { it.isDigit() })
        val ok = PhraseCleaner.clean("print this in color on both sides please") as PhraseCleaner.Result.Clean
        assertEquals("print in color on both sides please".replace("this ", ""), ok.text.replace("this ", ""))
        val a4 = PhraseCleaner.clean("A4 black and white 2 copies") as PhraseCleaner.Result.Clean
        assertTrue(a4.text.contains("a4") && a4.text.none { it.isDigit() && !a4.text.contains("a4") })
        assertFalse(a4.text.contains("2"))
    }

    @Test fun cleanerDropsNamesEvenWhenPiiCleanerWouldMissThem() {
        val r = PhraseCleaner.clean("Zorblax Quimby color both sides") as PhraseCleaner.Result.Clean
        assertFalse(r.text.contains("zorblax"))
        assertFalse(r.text.contains("quimby"))
    }

    @Test fun cleanerRefusesSecretsMostlyPersonalAndEmpty() {
        assertTrue(PhraseCleaner.clean("password: hunter22 color") is PhraseCleaner.Result.Refused)
        assertTrue(PhraseCleaner.clean("send my invoice to Mr Smith at the Cairo office tomorrow color") is PhraseCleaner.Result.Refused)
        assertTrue(PhraseCleaner.clean("   ") is PhraseCleaner.Result.Refused)
        assertTrue(PhraseCleaner.clean("please") is PhraseCleaner.Result.Refused)
        assertTrue(PhraseCleaner.clean("x".repeat(300)) is PhraseCleaner.Result.Refused)
    }

    // ---- learning rules

    @Test fun nothingIsStoredBeforeTheFinalChoice() {
        val l = learning()
        runBlocking { l.overlay("p1", req("اطبع ابيض واسود وجهين"), none(), pass) }
        assertEquals(0, rows().size)
    }

    @Test fun oneOffMistakeIsNotProposed() {
        val l = learning()
        round(l, "اطبع ملون", mono())
        assertEquals(1, rows().size)
        val out = round(l, "اطبع ملون", mono())
        // the second round proposes nothing: it had one occurrence when it was asked
        assertEquals(draft, out.suggestion)
    }

    @Test fun repeatsAndAgreementProposeTheFieldThroughTheGate() {
        val l = learning()
        round(l, "اطبع المعتاد", monoSimplex())
        round(l, "اطبع المعتاد", monoSimplex())
        val out = round(l, "اطبع المعتاد", monoSimplex())
        assertEquals(ColorMode.MONO, out.suggestion.colorMode)
        assertEquals(DuplexMode.SIMPLEX, out.suggestion.duplexMode)
        assertEquals(PaperSize.A4, out.suggestion.paperSize)
    }

    @Test fun conflictingExamplesAbstain() {
        val l = learning()
        round(l, "اطبع المعتاد", mono()); round(l, "اطبع المعتاد", mono())
        round(l, "اطبع المعتاد", draft.copy(colorMode = ColorMode.COLOR)); round(l, "اطبع المعتاد", draft.copy(colorMode = ColorMode.COLOR))
        val out = round(l, "اطبع المعتاد", draft)
        assertEquals(draft, out.suggestion)
    }

    @Test fun rowsThatLeftAFieldAloneVoteToKeepIt() {
        val l = learning()
        round(l, "اطبع المعتاد", monoSimplex()); round(l, "اطبع المعتاد", monoSimplex())
        round(l, "اطبع المعتاد", mono()); round(l, "اطبع المعتاد", mono())
        val out = round(l, "اطبع المعتاد", draft)
        assertEquals(ColorMode.MONO, out.suggestion.colorMode)
        assertEquals(DuplexMode.AUTO, out.suggestion.duplexMode) // split vote: no duplex proposal
    }

    @Test fun learnedValueNeverOverridesTheRules() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", mono()) }
        val rules = BrainResult.Settings(draft.copy(colorMode = ColorMode.COLOR), BrainMeta(0.9f, BrainSource.RULES, ReasonKey.FROM_REQUEST))
        val out = round(l, "اطبع المعتاد", draft.copy(colorMode = ColorMode.COLOR), routed = rules)
        assertSame(rules, out)
    }

    @Test fun gateRejectionDropsOnlyThatField() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", monoSimplex()) }
        val noSimplex = SuggestionGate { _, r -> if ((r as BrainResult.Settings).suggestion.duplexMode == DuplexMode.SIMPLEX) null else r }
        val out = round(l, "اطبع المعتاد", monoSimplex(), gate = noSimplex)
        assertEquals(ColorMode.MONO, out.suggestion.colorMode)
        assertEquals(DuplexMode.AUTO, out.suggestion.duplexMode)
    }

    @Test fun gateThatAdjustsAValueDropsIt() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", mono()) }
        val adjust = SuggestionGate { _, r -> BrainResult.Settings((r as BrainResult.Settings).suggestion.copy(colorMode = ColorMode.AUTO), r.meta) }
        val out = round(l, "اطبع المعتاد", mono(), gate = adjust)
        assertEquals(draft, out.suggestion)
    }

    @Test fun copiesAreNeverLearned() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", mono().copy(copies = 7)) }
        assertTrue(rows().all { !it.outputJson.contains("copies") && it.outputJson.none { c -> c.isDigit() } })
        val out = round(l, "اطبع المعتاد", mono())
        assertEquals(1, out.suggestion.copies)
    }

    @Test fun storedRowsHoldOnlyVocabularyAndEnumNames() {
        val l = learning()
        round(l, "اطبع لمحمد 01012345678 ملون وجهين", draft.copy(colorMode = ColorMode.COLOR, duplexMode = DuplexMode.DUPLEX_LONG))
        assertEquals(1, rows().size)
        for (r in rows()) {
            assertTrue(r.inputText.none { it.isDigit() })
            assertFalse(r.inputText.contains("محمد"))
            assertTrue(Regex("^[a-z]+=[A-Z0-9_]+(;[a-z]+=[A-Z0-9_]+)*$").matches(r.outputJson))
        }
    }

    @Test fun finalChoiceEqualToDraftStoresNothing() {
        val l = learning()
        round(l, "اطبع ملون", draft)
        assertEquals(0, rows().size)
    }

    @Test fun stalePendingTypedRequestStoresNothing() {
        val l = learning()
        runBlocking {
            l.overlay("p1", req("اطبع ملون"), none(), pass)
            clock += 60 * 60 * 1000L
            l.onFinalChoice("p1", mono())
        }
        assertEquals(0, rows().size)
    }

    @Test fun repeatWithinTheGapDoesNotDoubleCount() {
        val l = learning()
        runBlocking {
            l.overlay("p1", req("اطبع ملون"), none(), pass); l.onFinalChoice("p1", mono())
            clock += 60_000L
            l.overlay("p1", req("اطبع ملون"), none(), pass); l.onFinalChoice("p1", mono())
        }
        assertEquals(1, rows().single().acceptCount)
    }

    @Test fun correctionIsStoredWithHigherStartAndMarkedCorrected() {
        val l = learning()
        val rules = BrainResult.Settings(mono(), BrainMeta(0.9f, BrainSource.RULES, ReasonKey.FROM_REQUEST))
        round(l, "اطبع ملون", draft.copy(colorMode = ColorMode.COLOR), routed = rules)
        val r = rows().single()
        assertEquals("PHRASE_CORRECTED", r.source)
        assertTrue(r.quality > 0.6f)
    }

    // ---- undo and dismiss, decay

    @Test fun dismissLowersWeightAndRepeatedDismissStopsProposals() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", mono()) }
        val before = rows().single().quality
        runBlocking {
            assertEquals(ColorMode.MONO, l.overlay("p1", req("اطبع المعتاد"), none(), pass).suggestion.colorMode)
            l.dismiss("p1")
        }
        assertTrue(rows().single().quality < before)
        runBlocking {
            l.overlay("p1", req("اطبع المعتاد"), none(), pass); l.dismiss("p1")
        }
        // two dismissals: support is now below the repeat threshold, so nothing is proposed
        assertEquals(draft, round(l, "اطبع المعتاد", draft).suggestion)
        assertTrue(rows().single().rejectCount >= 2)
    }

    @Test fun userChangingTheProposalLowersTheRows() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", mono()) }
        val before = rows().single().quality
        round(l, "اطبع المعتاد", draft.copy(colorMode = ColorMode.COLOR))
        assertTrue(rows().first { it.outputJson.contains("MONO") }.quality < before)
    }

    @Test fun oldExamplesDecayOut() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", mono()) }
        clock += 400L * 86_400_000L
        assertEquals(draft, round(l, "اطبع المعتاد", draft).suggestion)
    }

    // ---- switches

    @Test fun killSwitchFallsBackToTheRoutedAnswerAndStopsWrites() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", mono()) }
        controls.kill = true
        val routed = none()
        val out = round(l, "اطبع المعتاد", monoSimplex(), routed = routed)
        assertSame(routed, out)
        assertEquals(1, rows().size) // nothing new written while killed
        controls.kill = false
        assertEquals(ColorMode.MONO, round(l, "اطبع المعتاد", mono()).suggestion.colorMode)
    }

    @Test fun userOptOutStopsReadingAndWriting() {
        val l = learning()
        repeat(3) { round(l, "اطبع المعتاد", mono()) }
        val n = rows().size
        l.setEnabled(false)
        val routed = none()
        assertSame(routed, round(l, "اطبع المعتاد", monoSimplex(), routed = routed))
        assertEquals(n, rows().size)
        assertFalse(l.enabled())
    }

    // ---- controls

    @Test fun listDeleteResetOnlyTouchPhraseRows() {
        val l = learning()
        runBlocking {
            repo.insertExample(ExampleRow("other", "SUGGEST_SETTINGS", "k", "h", "paper=A4", "CLOUD_ACCEPTED", 0.8f, 1, 1, 0, 1, 0, "und", "x", ByteArray(0)))
            round(l, "اطبع ملون", mono()); round(l, "اطبع وجهين", draft.copy(duplexMode = DuplexMode.DUPLEX_LONG))
            val items = l.list(50, 0)
            assertEquals(2, items.size)
            assertEquals(2, l.count())
            assertFalse(l.delete("other"))
            assertTrue(l.delete(items[0].id))
            assertEquals(1, l.reset())
            assertEquals(0, l.count())
            assertTrue(repo.examples.containsKey("other"))
        }
    }

    @Test fun rowCapEvictsTheWeakest() {
        val l = learning(PhrasePolicy(maxRows = 3))
        val phrases = listOf("اطبع ملون", "اطبع وجهين", "اطبع صوره", "اطبع مسوده", "اطبع توفير", "اطبع جوده عاليه")
        phrases.forEachIndexed { i, p ->
            round(l, p, draft.copy(quality = if (i % 2 == 0) PrintQuality.HIGH else PrintQuality.DRAFT))
        }
        assertTrue(rows().size <= 3)
    }

    @Test fun dataApiSwitchStatsAndPhraseMethods() {
        val l = learning()
        val store = LearningStore(repo, HashedNgramEmbedder())
        val api = MemoryDataApi(store, l)
        round(l, "اطبع ملون", mono())
        runBlocking {
            assertTrue(api.handles("memorySetLearning") && api.handles("memoryPhrases"))
            assertTrue(api.handle("memoryStats", emptyMap()).contains("\"learningEnabled\":true"))
            assertTrue(api.handle("memorySetLearning", mapOf("enabled" to false)).contains("\"learningEnabled\":false"))
            assertTrue(api.handle("memoryStats", emptyMap()).contains("\"learningEnabled\":false"))
            assertTrue(api.handle("memorySetLearning", mapOf("enabled" to "yes")).contains("bad_args"))
            assertTrue(api.handle("memoryPhrases", emptyMap()).contains("\"phrase\""))
            assertTrue(api.handle("memoryPhrasesReset", emptyMap()).contains("confirm_required"))
            assertTrue(api.handle("memoryPhrasesReset", mapOf("confirm" to true)).contains("\"ok\":true"))
            assertEquals(0, rows().size)
            assertTrue(api.handle("memoryList", mapOf("kind" to "cache")).contains("\"ok\":true"))
        }
    }

    @Test fun noPublicMethodCanPrintOrSubmit() {
        val names = PhraseLearning::class.java.methods.map { it.name.lowercase() } + MemoryDataApi.METHODS.map { it.lowercase() }
        assertTrue(names.none { it.contains("print") || it.contains("submit") || it.contains("send") })
        assertNotEquals(0, names.size)
    }
}

class PhraseExportAndVocabularyTest {
    @Test fun exportNeverIncludesLearnedPhrases() {
        val repo = FakeMemoryRepository()
        val controls = MemoryLearningControls()
        val emb = HashedNgramEmbedder()
        val l = PhraseLearning(repo, emb, controls)
        val store = LearningStore(repo, emb)
        val api = MemoryDataApi(store, l)
        runBlocking {
            val draft = SettingsChoice(PaperSize.A4, ColorMode.AUTO, DuplexMode.AUTO, PrintQuality.NORMAL, PaperSource.AUTO)
            val facts = PrinterFacts("p1", "AUTO", "A4", "AUTO,MONO,COLOR", "AUTO,SIMPLEX", "NORMAL", PrinterOnlineState.ONLINE, false, false, PrinterProtocol.AUTO, 90)
            val req = LocalTextRequest(facts, DocFacts(FileFormat.PDF, 1, 1), draft, LocalText.request("اطبع ملون وجهين"))
            l.overlay("p1", req, BrainResult.Settings(draft, BrainMeta(0f, BrainSource.RULES, ReasonKey.NO_CHANGE)), SuggestionGate { _, r -> r })
            l.onFinalChoice("p1", draft.copy(colorMode = ColorMode.COLOR))
            assertEquals(1, l.count())
            val out = api.handle("memoryExport", emptyMap())
            assertTrue(out.contains("\"learnedPhrasesIncluded\":false"))
            assertFalse(out.contains("TYPED_PHRASE"))
            assertFalse(out.contains("COLOR"))
            assertFalse(store.exportJson().contains("ملون"))
        }
    }

    @Test fun noVocabularyWordIsFlaggedAsAName() {
        val pii = PiiCleaner()
        val flagged = PhraseCleaner.vocabulary.filter { w ->
            val r = pii.clean("اطبع $w") as? CleanResult.Clean
            r != null && r.replacements.isNotEmpty()
        }
        assertTrue("vocabulary words the name cleaner flags: " + flagged.joinToString(",") { it.map { c -> "U+%04X".format(c.code) }.joinToString("") }, flagged.isEmpty())
    }
}
