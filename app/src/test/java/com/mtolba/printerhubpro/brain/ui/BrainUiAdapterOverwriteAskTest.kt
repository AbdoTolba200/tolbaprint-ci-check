package com.mtolba.printerhubpro.brain.ui

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.brain.BASE
import com.mtolba.printerhubpro.brain.BrainHandles
import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainRouter
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.Budgets
import com.mtolba.printerhubpro.brain.FakeConsent
import com.mtolba.printerhubpro.brain.FakeEnv
import com.mtolba.printerhubpro.brain.FakeMemory
import com.mtolba.printerhubpro.brain.LocalTextProvider
import com.mtolba.printerhubpro.brain.LocalTextRequest
import com.mtolba.printerhubpro.brain.PASS_ALL
import com.mtolba.printerhubpro.brain.PastPrint
import com.mtolba.printerhubpro.brain.PrintHistorySource
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.RulesProvider
import com.mtolba.printerhubpro.brain.memory.FakeMemoryRepository
import com.mtolba.printerhubpro.brain.memory.HashedNgramEmbedder
import com.mtolba.printerhubpro.brain.memory.LearningStore
import com.mtolba.printerhubpro.brain.memory.MemoryLearningControls
import com.mtolba.printerhubpro.brain.memory.PhraseLearning
import com.mtolba.printerhubpro.brain.BrainFacts
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.TextRequestReader
import com.mtolba.printerhubpro.brain.printFlowGate
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.model.safeProtocol
import com.mtolba.printerhubpro.printing.OptionAvailability
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.resolveCapabilityState
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * The one hop of the ask path that had no test: the adapter, between the router's [BrainResult.Ask] and the
 * view the bridge sends to Flutter.
 *
 * What is being held here is the row's actual claim, not a flag value: when the on-device model answers with
 * a question, the adapter reports the values it would change *marked as an ask*, and applies none of them.
 * The mark is [TextInterpretationView.overwriteAsk], because that is the field the screen tests before it
 * returns ahead of its apply block (print_request_field.dart:177, before onApply at :235): a view carrying
 * these same values with a null overwriteAsk is exactly the shape the app applies unasked.
 *
 * The mutation this test is built to catch: drop the `if (result is BrainResult.Ask)` branch in
 * [BrainUiAdapter.interpretRequest] and the answer falls to `result as? BrainResult.Settings` and returns
 * null; rename or bypass the `overwriteAsk = proposed.keys.toList()` argument and the view loses its mark.
 * Both turn this red. [BrainUiBridgeQuestionAnswerTest] cannot see either, because it builds the view it
 * feeds to the bridge itself.
 *
 * The adapter is reached through its own private constructor by reflection: it has no test seam, and adding
 * one would be a production change made for a test, which is a different kind of patch. Everything else is
 * the real object - a real [BrainRouter] over a real [PrinterRepository] under Robolectric, with only the
 * on-device model replaced, since that is the thing that produces an ask.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BrainUiAdapterOverwriteAskTest {

    private val printerId = "p-ask-adapter"
    private val memoryRepo = FakeMemoryRepository()

    /** The repository the last adapter was built on, so a diagnostic can read the row it reads. */
    private var lastRepo: PrinterRepository? = null

    /** No setting word the rules can act on, so the route goes on to the model. */
    private val text = "please make the report look nicer on the page"

    /**
     * The print setup draft the screen sends, spelled out as [BASE] so this request is the one
     * BrainRouterTest.routeTextOrAskReturnsTheQuestionInsteadOfNoChange already proves reaches the model
     * with an ask instead of stopping at the rules. Left as an empty map the draft would be the adapter's
     * own DEFAULT_DRAFT, which is all-AUTO and could make the routing rule read the request as
     * "nothing to change" - a different row of the router, not the one under test here.
     */
    private fun draft(): Map<String, String> = mapOf(
        "paperSize" to BASE.paperSize.name,
        "colorMode" to BASE.colorMode.name,
        "duplexMode" to BASE.duplexMode.name,
        "quality" to BASE.quality.name,
        "paperSource" to BASE.paperSource.name
    )

    /** The on-device model. Its answer is read from the request, so the ask's baseline is the request's own. */
    private class FakeText(private val answer: (LocalTextRequest) -> BrainResult?) : LocalTextProvider {
        var calls = 0
        override suspend fun interpret(request: LocalTextRequest): BrainResult.Settings? = null
        override suspend fun interpretOrAsk(request: LocalTextRequest): BrainResult? {
            calls++
            return answer(request)
        }
    }

    private fun printer() = PrinterDevice(
        id = printerId,
        name = "Office",
        ip = "10.20.30.40",
        ippSupported = true,
        onlineTruth = PrinterOnlineState.ONLINE.name,
        supportedPaperSources = "AUTO,TRAY1",
        supportedPaperSizes = "A4,LETTER",
        supportedQualities = "DRAFT,NORMAL,HIGH",
        supportedColorModes = "MONO,COLOR",
        supportedDuplexModes = "SIMPLEX,DUPLEX_LONG",
        // A printer whose capabilities were read and confirmed, which is the state production holds for a
        // probed printer. Without a confirmed truth every option resolves UNKNOWN, the gate normalises a
        // reading back to the current value, and the adapter answers null - a state a real probed printer
        // does not reach, so a fixture that describes it tests nothing.
        capabilityTruth = CapabilityAvailability.AVAILABLE.name
    )

    /**
     * The same printer before its capabilities were read. Nothing is confirmed, so the print flow cannot carry
     * a setting the reading names: it keeps the value the screen already shows and the screen says so. A real
     * printer reaches this state before it is probed; it is the state the refusal is for.
     */
    private fun printerThatReportedNothing() = printer().copy(
        capabilityTruth = CapabilityAvailability.NOT_REPORTED.name
    )

    /**
     * The other absence of an answer, and the one the cleanup still acts on: the device was asked and said
     * its capabilities are not supported. That is a confirmed no, so a list beside it is contradicted data.
     */
    private fun printerThatSaidItCannotDoThis() = printer().copy(
        capabilityTruth = CapabilityAvailability.UNSUPPORTED.name
    )

    private suspend fun newAdapter(
        device: PrinterDevice = printer(),
        answer: (LocalTextRequest) -> BrainResult?
    ): Pair<BrainUiAdapter, FakeText> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = PrinterRepository(context)
        lastRepo = repo
        repo.upsertPrinterRaw(device)
        assertNotNull(
            "test precondition: the printer the adapter will look up",
            repo.printers.first().firstOrNull { it.id == printerId }
        )
        val textProvider = FakeText(answer)
        val router = BrainRouter(
            RulesProvider(), null, null, PASS_ALL, FakeConsent(), FakeMemory(), FakeEnv(),
            Budgets(300, 300, 1000),
            localText = textProvider
        )
        val history = object : PrintHistorySource {
            override suspend fun recent(printerId: String, limit: Int): List<PastPrint> = emptyList()
        }
        val embedder = HashedNgramEmbedder()
        val ctor = BrainUiAdapter::class.java.declaredConstructors.first { it.parameterCount == 5 }
        ctor.isAccessible = true
        val built = ctor.newInstance(
            repo,
            BrainHandles(router, history),
            LearningStore(memoryRepo, embedder),
            PhraseLearning(memoryRepo, embedder, MemoryLearningControls()),
            BrainUiAdapter.SettingsSnapshot()
        ) as BrainUiAdapter
        return built to textProvider
    }

    /** Nothing the adapter can write from this call: no example, term, habit, cache row, audit row or print. */
    private fun assertNothingWasRecorded() {
        assertTrue("no example recorded", memoryRepo.examples.isEmpty())
        assertTrue("no glossary term recorded", memoryRepo.glossary.isEmpty())
        assertTrue("no habit recorded", memoryRepo.prefs.isEmpty())
        assertTrue("no cache row recorded", memoryRepo.cache.isEmpty())
        assertTrue("no audit row recorded", memoryRepo.audit.isEmpty())
        assertTrue("no print recorded", memoryRepo.prints.isEmpty())
    }

    @Test
    fun theModelsQuestionReachesTheScreenAsAnAskCarryingTheValuesItWouldChange() = runBlocking {
        val (adapter, model) = newAdapter { request ->
            BrainResult.Ask(
                request.current,
                request.current.copy(colorMode = ColorMode.COLOR),
                BrainMeta(0.75f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST)
            )
        }

        val view = adapter.interpretRequest(printerId, text, draft(), null, null, null)

        assertEquals("the model was read once", 1, model.calls)
        assertNotNull("an ask is a view, not a null", view)
        val v = view!!
        assertEquals(mapOf("colorMode" to "COLOR"), v.values)
        assertEquals("every value it reports is named by the ask", v.values.keys.toList(), v.overwriteAsk)
        assertNull("an ask is not a rule answer", v.answer)
        assertNothingWasRecorded()
    }

    /**
     * The model asked but kept every setting. The view still has to arrive marked as an ask with no keys,
     * because that is what the bridge turns into a bare `true` (BrainUiBridge.kt:201-217) and what the screen
     * reads as "ask, nothing named". A null here would be read as an ordinary suggestion.
     */
    @Test
    fun anAskThatKeepsEverySettingArrivesMarkedWithNoKeys() = runBlocking {
        val (adapter, model) = newAdapter { request ->
            BrainResult.Ask(
                request.current,
                request.current,
                BrainMeta(0.75f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST)
            )
        }

        val v = adapter.interpretRequest(printerId, text, draft(), null, null, null)!!

        assertEquals("the model was read once", 1, model.calls)
        assertTrue("nothing to propose", v.values.isEmpty())
        assertEquals(emptyList<String>(), v.overwriteAsk)
        assertNull(v.answer)
        assertNothingWasRecorded()
    }

    /**
     * The same reading without a question. This is the control: it proves the mark above is the ask branch's
     * doing and not something the adapter sets on every view. If a future change makes the adapter always
     * fill overwriteAsk, this goes red.
     *
     * It is also the only test in this class that reaches the print-flow gate, which is why it is the one that
     * can go red with nothing wrong in the adapter's own logic: a reading the gate will not carry comes back as
     * the current value, the suggestion equals the draft, and the adapter answers null. The assertions below
     * read the same row and build the same gate the adapter builds, from outside it, so a red run names the
     * input instead of ending at a null pointer.
     *
     * Recorded here, not asserted, because the Flutter side is not reachable from a JVM test: a null view
     * leaves the bridge as `{ok: false, error: "NONE"}` (BrainUiBridge.kt:197 and :434) and the screen renders
     * 'request.none', "Could not match that to a setting. Choose below." That sentence is false for this case -
     * the request was matched to a setting, and the printer cannot carry it - and the app already has the true
     * one, 'request.unsupported', "This printer does not offer that option. Nothing changed.", which nothing on
     * this path can reach.
     */
    @Test
    fun anOrdinaryReadingIsNotMarkedAsAnAsk() = runBlocking {
        val (adapter, model) = newAdapter { request ->
            BrainResult.Settings(
                request.current.copy(colorMode = ColorMode.COLOR),
                BrainMeta(0.9f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST)
            )
        }

        // The purge a cold start runs, run here once and awaited, so everything below is asserted after it has
        // definitely happened. Before this seam existed the same Kotlin was green on one run and red on the
        // next: init's purge and the fixture's own write raced, and whichever lost decided the result.
        lastRepo!!.runCapabilityCleanupForTest()

        val row = lastRepo!!.printers.first().first { it.id == printerId }
        assertEquals(
            "capabilityTruth on the row the adapter reads",
            CapabilityAvailability.AVAILABLE.name,
            row.capabilityTruth
        )
        assertEquals("supportedColorModes on the row the adapter reads", "MONO,COLOR", row.supportedColorModes)
        val support = resolveCapabilityState(
            printer = row,
            protocol = row.resolveRequestedProtocol(safeProtocol(row.defaultProtocol)),
            hasPdfPageSelection = false
        ).support
        assertEquals(
            "colour selectable for this row on the direct backend path",
            OptionAvailability.AVAILABLE,
            support.color
        )
        val probe = TextRequestReader.request(
            BrainFacts.printer(row),
            DocFacts(FileFormat.OTHER, pageCount = 1, fileCount = 1),
            TextRequestReader.draftOf(draft(), BASE),
            text
        )
        val gated = printFlowGate(support, PrintExecutionPath.DIRECT_BACKEND).validate(
            probe.structuredRequest(),
            BrainResult.Settings(
                probe.current.copy(colorMode = ColorMode.COLOR),
                BrainMeta(0.9f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST)
            )
        )
        assertEquals(
            "the gate keeps the model's colour reading instead of substituting the draft",
            ColorMode.COLOR,
            (gated as? BrainResult.Settings)?.suggestion?.colorMode
        )
        val v = adapter.interpretRequest(printerId, text, draft(), null, null, null)!!

        // After the call, not before it. This line used to sit above interpretRequest and asserted that the
        // model had been read once at a point where nothing had asked it anything, so it could never pass; the
        // row assertion above it failed first on every run and kept that hidden. Run 223 is the first run where
        // the row survived the purge, which is why the second defect in this test became visible at all.
        assertEquals("the model was read once", 1, model.calls)

        assertEquals(mapOf("colorMode" to "COLOR"), v.values)
        assertNull("a reading that asked nothing carries no mark", v.overwriteAsk)
        assertTrue("nothing was refused, so nothing is reported as refused", v.refused.isEmpty())
        assertNull(v.answer)
    }

    /**
     * The reading the print flow cannot carry. This is the case that used to answer null: the request was
     * understood - colour - and the printer cannot do it, so the adapter answered nothing at all and the
     * screen told the person its words could not be matched to a setting. Nothing is applied here either: the
     * screen keeps the settings it shows and the print goes out with them, with one line saying which setting
     * stayed as it was.
     */
    @Test
    fun aReadingThePrinterCannotCarryReachesTheScreenAsARefusalNamingTheSetting() = runBlocking {
        val (adapter, model) = newAdapter(device = printerThatReportedNothing()) { request ->
            BrainResult.Settings(
                request.current.copy(colorMode = ColorMode.COLOR),
                BrainMeta(0.9f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST)
            )
        }

        val v = adapter.interpretRequest(printerId, text, draft(), null, null, null)
        assertEquals("the model was read once", 1, model.calls)
        assertNotNull("a refused reading is a view, not a null", v)
        val view = v!!
        assertTrue("nothing is applied: the screen keeps what it shows", view.values.isEmpty())
        assertNull("a refusal is not an ask", view.overwriteAsk)
        assertEquals(
            "the setting that stayed as it was, with the value that was asked for",
            mapOf("colorMode" to "COLOR"),
            view.refused
        )
        assertEquals(
            "the reason the screen turns into its own sentence",
            "NOT_SUPPORTED",
            view.refusalCode
        )
        assertNull(view.answer)
    }

    /**
     * The purge the seam runs, held to what it is for. The test above says a confirmed row keeps its option
     * lists; this says the purge still clears a row whose capabilities were never confirmed. Without it, a
     * seam that did nothing at all would leave the other test green - a check only ever seen passing.
     */
    @Test
    fun theColdStartPurgeClearsOnlyTheRowThePrinterSaidItCannotDo() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = PrinterRepository(context)
        // The repository's cold-start pass (which includes the purge this test is about) runs on a
        // background coroutine. Seeding before it lands let it clear the row below mid-test, so the
        // precondition read "" and the assertion that follows never got to run: the failure was the
        // race, not the purge. Wait for the pass the repository started, then seed.
        repo.awaitColdStartPassForTest()
        repo.upsertPrinterRaw(printer())
        repo.upsertPrinterRaw(printerThatReportedNothing().copy(id = "p-ask-nothing-reported"))
        repo.upsertPrinterRaw(printerThatSaidItCannotDoThis().copy(id = "p-ask-unsupported"))
        assertEquals(
            "test precondition: the row that reported nothing carries its lists before the purge",
            "MONO,COLOR",
            repo.printers.first().first { it.id == "p-ask-nothing-reported" }.supportedColorModes
        )

        repo.runCapabilityCleanupForTest()

        val rows = repo.printers.first()
        assertEquals(
            "a confirmed row keeps the colour list it was given",
            "MONO,COLOR",
            rows.first { it.id == printerId }.supportedColorModes
        )
        assertEquals(
            "a row the printer said it cannot do this for keeps nothing: the list contradicts a confirmed no",
            "",
            rows.first { it.id == "p-ask-unsupported" }.supportedColorModes
        )
        assertEquals(
            "a row that was asked and reported nothing keeps its list: no answer is not a no",
            "MONO,COLOR",
            rows.first { it.id == "p-ask-nothing-reported" }.supportedColorModes
        )
    }
}
