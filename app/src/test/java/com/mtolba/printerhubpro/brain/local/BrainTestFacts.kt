package com.mtolba.printerhubpro.brain.local

import com.mtolba.printerhubpro.brain.BrainMeta
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.MemoryExample
import com.mtolba.printerhubpro.brain.PrinterFacts
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol

internal fun testPrinter(
    online: PrinterOnlineState = PrinterOnlineState.ONLINE,
    paperSizes: String = "A4 LETTER",
    colorModes: String = "AUTO MONO",
) = PrinterFacts(
    id = "printer-1",
    supportedPaperSources = "AUTO TRAY1 TRAY2 MP",
    supportedPaperSizes = paperSizes,
    supportedColorModes = colorModes,
    supportedDuplexModes = "AUTO DUPLEX_LONG",
    supportedQualities = "DRAFT NORMAL HIGH",
    online = online,
    paperIssue = false,
    lowToner = false,
    recommendedProtocol = PrinterProtocol.AUTO,
    readiness = 80,
)

internal val testDoc = DocFacts(FileFormat.PDF, 3, 1)

internal val testCurrent = SettingsChoice(
    paperSize = PaperSize.A4,
    colorMode = ColorMode.AUTO,
    duplexMode = DuplexMode.AUTO,
    quality = PrintQuality.NORMAL,
    paperSource = PaperSource.AUTO,
    copies = 1,
)

internal fun suggestRequest(
    printer: PrinterFacts = testPrinter(),
    doc: DocFacts = testDoc,
    current: SettingsChoice = testCurrent,
) = BrainRequest.SuggestSettings(printer, doc, emptyList(), current)

internal fun settingsExample(quality: PrintQuality = PrintQuality.HIGH) = MemoryExample(
    suggestRequest(),
    BrainResult.Settings(testCurrent.copy(quality = quality), BrainMeta(0.7f, BrainSource.RULES, ReasonKey.FROM_RECENT_PRINTS)),
)

internal fun faultExample() = MemoryExample(
    BrainRequest.ExplainFault(com.mtolba.printerhubpro.brain.FaultCode.PAPER_JAMMED, testPrinter()),
    BrainResult.Fault(
        com.mtolba.printerhubpro.brain.FaultCode.PAPER_JAMMED,
        listOf(com.mtolba.printerhubpro.brain.ActionKey.CLEAR_JAM),
        BrainMeta(0.7f, BrainSource.RULES, ReasonKey.RULE),
    ),
)

/** Stands in for the runtime so the codec and the text reader can be tested without a model. */
internal class FakeInference(var outcome: LocalOutcome = ok("{}")) : LocalInference {
    var calls = 0
    var lastTask: LocalTask? = null
    var failure: RuntimeException? = null

    override suspend fun infer(task: LocalTask): LocalOutcome {
        calls++
        lastTask = task
        failure?.let { throw it }
        return outcome
    }
}

internal fun ok(text: String, complete: Boolean = true) = LocalOutcome.Output(
    text,
    complete,
    InferMetrics(promptTokens = 100, newTokens = 20, prefillMs = 5, decodeMs = 10, stop = StopReason.JSON_CLOSED),
)
