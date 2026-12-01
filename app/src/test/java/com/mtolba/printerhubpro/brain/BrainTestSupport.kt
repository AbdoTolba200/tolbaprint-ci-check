package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol

internal fun facts(
    id: String = "p1",
    sizes: String = "A4,LETTER",
    colors: String = "MONO,COLOR",
    duplex: String = "SIMPLEX,DUPLEX_LONG",
    sources: String = "AUTO,TRAY1"
) = PrinterFacts(
    id = id,
    supportedPaperSources = sources,
    supportedPaperSizes = sizes,
    supportedColorModes = colors,
    supportedDuplexModes = duplex,
    supportedQualities = "DRAFT,NORMAL,HIGH",
    online = PrinterOnlineState.ONLINE,
    paperIssue = false,
    lowToner = false,
    recommendedProtocol = PrinterProtocol.IPP,
    readiness = 100
)

internal val BASE = SettingsChoice(PaperSize.A4, ColorMode.MONO, DuplexMode.SIMPLEX, PrintQuality.NORMAL, PaperSource.AUTO)

internal fun past(
    kind: DocKind = DocKind.TEXT_DOCUMENT,
    at: Long,
    printer: String = "p1",
    ok: Boolean = true,
    choice: SettingsChoice = BASE
) = PastPrint(printer, kind, choice, at, ok)

internal fun suggest(
    history: List<PastPrint> = emptyList(),
    format: FileFormat = FileFormat.PDF,
    pages: Int = 2,
    printer: PrinterFacts = facts(),
    current: SettingsChoice = BASE
) = BrainRequest.SuggestSettings(printer, DocFacts(format, pages, 1), history, current)

internal class FakeEnv(
    var network: Boolean = true,
    var localReady: Boolean = true
) : RouterEnv {
    override fun nowMs(): Long = System.currentTimeMillis()
    override fun networkAvailable(): Boolean = network
    override fun localModelReady(): Boolean = localReady
}

internal class FakeConsent(var allowed: Boolean = true) : ConsentStore {
    override fun isCloudAllowed(): Boolean = allowed
    override fun consentVersion(): Int = 1
}

internal class FakeMemory(var failOnExamples: Boolean = false) : MemoryStore {
    val recorded = mutableListOf<Pair<BrainRequest, BrainResult>>()
    var exampleCalls = 0
    override suspend fun examples(request: BrainRequest, limit: Int): List<MemoryExample> {
        exampleCalls++
        if (failOnExamples) error("memory down")
        return emptyList()
    }
    override suspend fun recordAccepted(request: BrainRequest, result: BrainResult) {
        recorded += request to result
    }
}

/** Passes settings through unchanged (stands in for the print-flow gate in router tests). */
internal val PASS_ALL = SuggestionGate { _, r -> r }

internal class FakeProvider(
    override val source: BrainSource,
    private val block: suspend (BrainRequest) -> BrainResult?
) : DecisionProvider {
    var calls = 0
    override suspend fun decide(request: BrainRequest, examples: List<MemoryExample>): BrainResult? {
        calls++
        return block(request)
    }
}

internal fun settings(source: BrainSource, confidence: Float, choice: SettingsChoice = BASE.copy(colorMode = ColorMode.COLOR)) =
    BrainResult.Settings(choice, BrainMeta(confidence, source, ReasonKey.RULE))

internal class ExampleMemory : MemoryStore {
    var calls = 0
    override suspend fun examples(request: BrainRequest, limit: Int): List<MemoryExample> {
        calls++
        return listOf(MemoryExample(request, settings(BrainSource.RULES, 0.9f)))
    }
    override suspend fun recordAccepted(request: BrainRequest, result: BrainResult) = Unit
}

internal class ExampleSpy(override val source: BrainSource) : DecisionProvider {
    var seenExamples = -1
    override suspend fun decide(request: BrainRequest, examples: List<MemoryExample>): BrainResult? {
        seenExamples = examples.size
        return settings(source, 0.6f)
    }
}
