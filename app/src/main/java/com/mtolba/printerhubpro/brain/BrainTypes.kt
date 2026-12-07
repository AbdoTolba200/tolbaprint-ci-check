package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol

/**
 * Decision layer vocabulary. Everything here is a closed enum, a number or an id, never free text,
 * so what a provider may be sent (and what it may answer) is defined by the types, not by a string
 * filter. Printer ids are internal and must be dropped by any cloud serializer.
 */
enum class BrainSource { RULES, LOCAL_MODEL, CLOUD }

enum class TaskType { SUGGEST_SETTINGS, EXPLAIN_FAULT, CLASSIFY_DOCUMENT, NAME_SCAN, CHAT }

enum class DocKind { PHOTO, TEXT_DOCUMENT, SPREADSHEET, SLIDES, FORM, RECEIPT, ID_CARD, OTHER }

enum class FileFormat { PDF, IMAGE, DOCX, XLSX, PPTX, TEXT, OTHER }

enum class FaultCode {
    PRINTER_OFFLINE,
    PAPER_EMPTY,
    PAPER_JAMMED,
    TONER_LOW,
    TONER_EMPTY,
    TRAY_MISMATCH,
    SLOW_RESPONSE,
    UNKNOWN
}

enum class ActionKey {
    CHECK_POWER_AND_NETWORK,
    REFILL_PAPER,
    CLEAR_JAM,
    REPLACE_TONER,
    SWITCH_TRAY,
    RETRY_LATER,
    USE_ANOTHER_PRINTER
}

/**
 * Where the printer's default paper size came from. Spec 8.30: only the printer's own answer may
 * be called its default, and a size the app picked from the supported list is never that.
 */
enum class DefaultPaperSizeSource { PRINTER_SAID, NOT_REPORTED }

/** Why a suggestion was made. Maps to a plain-language line in the UI. */
enum class ReasonKey { FROM_RECENT_PRINTS, DOC_TYPE_DEFAULT, PRINTER_LIMITS, FROM_REQUEST, NO_CHANGE, RULE }

data class PrinterFacts(
    val id: String,
    val supportedPaperSources: String,
    val supportedPaperSizes: String,
    val supportedColorModes: String,
    val supportedDuplexModes: String,
    val supportedQualities: String,
    val online: PrinterOnlineState,
    val paperIssue: Boolean,
    val lowToner: Boolean,
    val recommendedProtocol: PrinterProtocol,
    /** SmartAdvisor.readinessScore, or -1 when the printer does not report enough. */
    val readiness: Int,
    /** The printer's own default media as it answered (IPP media-default); empty when it did not. */
    val defaultPaperSize: String = "",
    /** Whether [defaultPaperSize] is the printer's answer or simply absent. */
    val defaultPaperSizeSource: DefaultPaperSizeSource = DefaultPaperSizeSource.NOT_REPORTED,
    /** Spec 31.3: the media the printer says is loaded right now; empty when it did not say. */
    val loadedMedia: List<String> = emptyList(),
    /** Whether [loadedMedia] is the printer's answer or simply absent. */
    val loadedMediaReported: Boolean = false
)

data class DocFacts(
    val format: FileFormat,
    val pageCount: Int,
    val fileCount: Int,
    val kindHint: DocKind? = null
)

/**
 * The fields a suggestion may change. Protocol and page range are never suggested. [copies] is
 * never inferred from history or a model's guess: only the user's own typed request
 * (RulesTextInterpreter) may change it, and it keeps the current value everywhere else.
 */
data class SettingsChoice(
    val paperSize: PaperSize,
    val colorMode: ColorMode,
    val duplexMode: DuplexMode,
    val quality: PrintQuality,
    val paperSource: PaperSource,
    val copies: Int = 1
)

data class PastPrint(
    val printerId: String,
    val kind: DocKind,
    val choice: SettingsChoice,
    val atMillis: Long,
    val succeeded: Boolean
)

sealed interface BrainRequest {
    val task: TaskType

    data class SuggestSettings(
        val printer: PrinterFacts,
        val doc: DocFacts,
        val history: List<PastPrint>,
        val current: SettingsChoice
    ) : BrainRequest {
        override val task: TaskType get() = TaskType.SUGGEST_SETTINGS
    }

    data class ExplainFault(val fault: FaultCode, val printer: PrinterFacts) : BrainRequest {
        override val task: TaskType get() = TaskType.EXPLAIN_FAULT
    }

    data class ClassifyDocument(val doc: DocFacts) : BrainRequest {
        override val task: TaskType get() = TaskType.CLASSIFY_DOCUMENT
    }

    data class NameScan(
        val kind: DocKind,
        val year: Int,
        val month: Int,
        val day: Int,
        val sequence: Int
    ) : BrainRequest {
        override val task: TaskType get() = TaskType.NAME_SCAN
    }
}

/**
 * A suggestion together with the request that produced it and the settings the user had at that
 * moment. Carrying the baseline here (not in the controller) keeps concurrent suggestions apart.
 */
data class SettingsProposal(
    val request: BrainRequest.SuggestSettings,
    val result: BrainResult.Settings,
    val baseline: SettingsChoice
)

data class BrainMeta(val confidence: Float, val source: BrainSource, val reason: ReasonKey) {
    init {
        require(confidence in 0f..1f) { "confidence must be within 0..1" }
    }
}

sealed interface BrainResult {
    val meta: BrainMeta
    val task: TaskType

    data class Settings(
        val suggestion: SettingsChoice,
        override val meta: BrainMeta,
        /**
         * The settings this reading named that the print flow would not carry, with the value that was
         * asked for, and [refusalCode] naming why (the codes the screen turns into its own sentence per
         * setting). Empty when nothing was refused.
         *
         * The gate is the only writer. A reading the printer cannot take is reported here instead of
         * being dropped: a dropped reading reaches the person as "could not match that to a setting",
         * which blames their wording for the printer's limit.
         */
        val refused: Map<String, String> = emptyMap(),
        val refusalCode: String = ""
    ) : BrainResult {
        override val task: TaskType get() = TaskType.SUGGEST_SETTINGS
    }

    /**
     * The model wants to ask before changing a setting the user already chose. This is never a
     * settings change: nothing may apply it, and a consumer that does not handle it must not compile
     * (every `when` over BrainResult is exhaustive on purpose). [proposed] is null when the model kept
     * every setting as it was, which is what it normally does when it asks.
     */
    data class Ask(
        val current: SettingsChoice,
        val proposed: SettingsChoice?,
        override val meta: BrainMeta
    ) : BrainResult {
        override val task: TaskType get() = TaskType.SUGGEST_SETTINGS
    }

    data class Fault(
        val fault: FaultCode,
        val actions: List<ActionKey>,
        override val meta: BrainMeta
    ) : BrainResult {
        override val task: TaskType get() = TaskType.EXPLAIN_FAULT
    }

    data class Classification(val kind: DocKind, override val meta: BrainMeta) : BrainResult {
        override val task: TaskType get() = TaskType.CLASSIFY_DOCUMENT
    }

    data class ScanName(val name: String, override val meta: BrainMeta) : BrainResult {
        override val task: TaskType get() = TaskType.NAME_SCAN
    }
}
