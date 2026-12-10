package com.mtolba.printerhubpro.printing

import android.net.Uri
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.parseCapabilityAvailability
import com.mtolba.printerhubpro.model.parseColorModes
import com.mtolba.printerhubpro.model.parseDuplexModes
import com.mtolba.printerhubpro.model.parsePaperSizes
import com.mtolba.printerhubpro.model.parsePaperSources
import com.mtolba.printerhubpro.model.parseQualities
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.model.supportedProtocolsOrdered
import com.mtolba.printerhubpro.util.PrintDocumentHelper.PreparedPrintFile
import java.io.File
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

enum class OptionAvailability {
    AVAILABLE,
    LIMITED,
    UNKNOWN,
    UNSUPPORTED
}

fun OptionAvailability.isSelectable(): Boolean {
    return this == OptionAvailability.AVAILABLE || this == OptionAvailability.LIMITED
}

data class PrintOptionSupport(
    val copies: OptionAvailability,
    val paperSize: OptionAvailability,
    val tray: OptionAvailability,
    val duplex: OptionAvailability,
    val color: OptionAvailability,
    val quality: OptionAvailability,
    val scaling: OptionAvailability,
    val margins: OptionAvailability,
    val pageRange: OptionAvailability,
    /** Spec 34.26: what the picker says about margins on this path, instead of a dead control. */
    val marginNote: String = ""
) {
    fun unsupportedReasons(): List<String> {
        val reasons = mutableListOf<String>()
        when (copies) {
            OptionAvailability.LIMITED -> reasons += "عدد النسخ يُدار من التطبيق في هذا المسار وقد يكون أبطأ."
            OptionAvailability.UNKNOWN -> reasons += "دعم عدد النسخ غير مؤكد في هذا المسار."
            OptionAvailability.UNSUPPORTED -> reasons += "عدد النسخ غير متاح في هذا المسار."
            else -> Unit
        }
        if (paperSize != OptionAvailability.AVAILABLE) reasons += "مقاس الورق غير متحكم فيه بالكامل عبر هذا البروتوكول."
        if (tray != OptionAvailability.AVAILABLE) reasons += "اختيار الدرج غير متحكم فيه بالكامل عبر هذا البروتوكول."
        if (duplex != OptionAvailability.AVAILABLE) reasons += "الطباعة على الوجهين غير متحكم فيها بالكامل عبر هذا البروتوكول."
        if (color != OptionAvailability.AVAILABLE) reasons += "وضع الألوان غير متحكم فيه بالكامل عبر هذا البروتوكول."
        if (quality != OptionAvailability.AVAILABLE) reasons += "الجودة غير متحكم فيها بالكامل عبر هذا البروتوكول."
        if (scaling != OptionAvailability.AVAILABLE) reasons += "التحجيم غير متحكم فيه بالكامل عبر هذا البروتوكول."
        if (margins != OptionAvailability.AVAILABLE) {
            reasons += marginNote.ifBlank { "خيارات الهوامش متاحة للتشخيص فقط حاليًا." }
        }
        if (pageRange == OptionAvailability.UNSUPPORTED) reasons += "نطاق الصفحات غير متاح للمصدر المحدد."
        return reasons
    }
}

data class PrintDocumentInputState(
    val uris: List<Uri> = emptyList(),
    val isSinglePdf: Boolean = false,
    val totalPages: Int = 0,
    val selectedPages: Set<Int> = emptySet()
) {
    val hasDocuments: Boolean get() = uris.isNotEmpty()
}

data class PrintPreviewState(
    val firstPageReady: Boolean,
    val totalPages: Int,
    val lazyRenderingEnabled: Boolean,
    val error: String? = null
)

enum class PreviewKind {
    NONE,
    PDF_SINGLE,
    FILE_SUMMARY,
    UNSUPPORTED
}

data class DocumentPreviewState(
    val kind: PreviewKind = PreviewKind.NONE,
    val loading: Boolean = false,
    val totalPages: Int = 0,
    val message: String = "لم يتم اختيار مستند",
    val fileNames: List<String> = emptyList()
)

data class PageSelectionState(
    val totalPages: Int = 0,
    val selectedPages: Set<Int> = emptySet(),
    val pageRangeText: String = "All",
    val error: String? = null
) {
    val hasPageSelection: Boolean get() = totalPages > 0
    val canSubmit: Boolean get() = error == null && (totalPages <= 0 || selectedPages.isNotEmpty())
}

data class CapabilityState(
    val truth: CapabilityAvailability,
    val protocolOptions: List<PrinterProtocol>,
    val paperSources: List<PaperSource>,
    val paperSizes: List<PaperSize>,
    val qualities: List<PrintQuality>,
    val colorModes: List<ColorMode>,
    val duplexModes: List<DuplexMode>,
    val mediaTypes: List<String>,
    val support: PrintOptionSupport,
    val hintPaperSources: List<PaperSource> = emptyList(),
    val hintPaperSizes: List<PaperSize> = emptyList(),
    val hintQualities: List<PrintQuality> = emptyList(),
    val hintColorModes: List<ColorMode> = emptyList(),
    val hintDuplexModes: List<DuplexMode> = emptyList(),
    val hintMediaTypes: List<String> = emptyList(),
    val source: String
) {
    val hasConfirmedOptions: Boolean
        get() = truth == CapabilityAvailability.AVAILABLE || truth == CapabilityAvailability.LIMITED

    /**
     * Whether this printer's own answer lets a job go out.
     *
     * [hasConfirmedOptions] is about evidence: the printer enumerated its options. Submission is not
     * the same question. A printer that answered the attributes query and enumerated nothing
     * (NOT_REPORTED) has still answered, and a printer that did not report a value means the app
     * uses the printer's own default for it - never that the printer cannot print. Gating the send
     * on evidence refused a healthy printer: run 48196752872's setup screen refused the job with
     * "The printer cannot print these settings: paperSize: UNKNOWN; ..." for a printer answering IPP.
     *
     * Only explicit negative evidence (UNSUPPORTED) is a reason to refuse here.
     */
    val allowsSubmission: Boolean
        get() = capabilityAllowsSubmission(truth)
    val hasAnyHints: Boolean
        get() = hintPaperSources.isNotEmpty() ||
            hintPaperSizes.isNotEmpty() ||
            hintQualities.isNotEmpty() ||
            hintColorModes.isNotEmpty() ||
            hintDuplexModes.isNotEmpty() ||
            hintMediaTypes.isNotEmpty()
}

data class SubmissionState(
    val busy: Boolean = false,
    val lastRequestId: String = "",
    val lastError: String? = null
)

enum class PrintExecutionPath {
    DIRECT_BACKEND,
    ANDROID_FRAMEWORK,
    ANDROID_PRINT_SERVICE
}

data class CanonicalOptionHonoring(
    val copies: Boolean,
    val paperSize: Boolean,
    val tray: Boolean,
    val duplex: Boolean,
    val color: Boolean,
    val quality: Boolean,
    val scaling: Boolean,
    val pageRange: Boolean
)

data class CanonicalPreparedDocument(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sourceUri: Uri? = null,
    val tempFile: File? = null,
    val pageCount: Int? = null,
    val fromPageFiltering: Boolean = false
) {
    fun toPreparedFile(): PreparedPrintFile {
        return PreparedPrintFile(
            displayName = displayName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            sourceUri = sourceUri,
            tempFile = tempFile,
            pageCount = pageCount
        )
    }

    companion object {
        fun fromPreparedFile(file: PreparedPrintFile, fromPageFiltering: Boolean = false): CanonicalPreparedDocument {
            return CanonicalPreparedDocument(
                displayName = file.displayName,
                mimeType = file.mimeType,
                sizeBytes = file.sizeBytes,
                sourceUri = file.sourceUri,
                tempFile = file.tempFile,
                pageCount = file.pageCount,
                fromPageFiltering = fromPageFiltering
            )
        }
    }
}

data class CanonicalPrintPlan(
    val requestId: String,
    val printerId: String,
    val executionPath: PrintExecutionPath,
    val selectedProtocol: PrinterProtocol,
    val sourceUris: List<Uri>,
    val preparedDocuments: List<CanonicalPreparedDocument>,
    val selectedPages: Set<Int>,
    val totalPages: Int,
    val pageRangeText: String,
    val requestedPayload: PrintPayload,
    val effectivePayload: PrintPayload,
    val support: PrintOptionSupport,
    val honoring: CanonicalOptionHonoring,
    val limitations: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    /**
     * 30.2 stage B: whether the decision that accompanied this plan said the user had to confirm it, and
     * whether a human gesture submitted this exact plan.
     *
     * They live on the plan because the row forbids the other shape: a flag the UI has to remember to
     * pass at send time. The host fills them where it handles the gesture, and the submission guard
     * refuses a plan that needed confirmation and carries no answer.
     */
    val neededConfirmation: Boolean = false,
    val confirmed: Boolean = false
) {
    val hasPreparedFilteredDocument: Boolean
        get() = preparedDocuments.any { it.fromPageFiltering }

    fun withPreparedDocuments(documents: List<CanonicalPreparedDocument>): CanonicalPrintPlan {
        return copy(preparedDocuments = documents)
    }

    fun preparedFilesForSubmit(): List<PreparedPrintFile> {
        return preparedDocuments.map { it.toPreparedFile() }
    }
}

/**
 * 6.19: the job's own settings as the validator sees them, built from a payload.
 *
 * It lives here, not inside the repository, so it can be tested without an Android Context - the
 * validator hop is exactly what nobody could see while this mapping sat in a private member.
 *
 * pagesPerSheet is the n-up the user actually picked, or 1 when nobody picked, because 1 is this
 * vocabulary's "no n-up". It used to be hardcoded to 1, so the validator never saw a 4-up.
 * collate follows the payload's own setting. It used to be hardcoded to false here, on the reasoning that
 * collation was not a payload field and nothing sent one - which was true, and was the defect: an app that
 * takes copies and cannot collate hands the person 1,1,1,2,2,2. The framing transports still collate by
 * construction (each copy is its own COPIES=1 segment); an IPP job now carries the word in
 * multiple-document-handling when the printer reported that it can, so the validator has something real
 * to check and the job has something real to send.
 */
internal fun PrintPayload.toJobSettingsRequest() = JobSettingsRequest(
    copies = copies,
    pagesPerSheet = pagesPerSheet ?: 1,
    collate = collate,
    paperSize = paperSize,
    paperSource = paperSource,
    colorMode = colorMode,
    duplexMode = duplexMode,
    quality = quality,
    mediaType = mediaType,
    pageRange = pageRange,
    // 6.20: the flag travels with the job so the send path can be refused for it.
    borderless = borderless
)

/**
 * The job settings a validation call is about, from the three arguments the bridge sends.
 *
 * printerId, copies and collate are the contract's required fields, so a null among those is a broken
 * call and comes back as null. pagesPerSheet is optional: nobody choosing a value is the ordinary
 * case, and 1 is this vocabulary's "no n-up" - the same rule PrintPayload.toJobSettingsRequest
 * applies on the send path. Treating its absence as a missing argument is what run 48209415241 hit:
 * the host answered "not checked", and the setup screen refused to open the confirmation for a
 * printer that had reported its settings.
 */
internal fun jobSettingsFromValidationCall(
    copies: Int?,
    pagesPerSheet: Int?,
    collate: Boolean?
): JobSettingsRequest? = if (copies == null || collate == null) {
    null
} else {
    JobSettingsRequest(copies = copies, pagesPerSheet = pagesPerSheet ?: 1, collate = collate)
}

data class CanonicalPayloadPlan(
    val payload: PrintPayload,
    val honoring: CanonicalOptionHonoring,
    val limitations: List<String>
)

data class PrintSetupState(
    val printer: PrinterDevice? = null,
    val documentInput: PrintDocumentInputState = PrintDocumentInputState(),
    val documentPreview: DocumentPreviewState = DocumentPreviewState(),
    val pageSelection: PageSelectionState = PageSelectionState(),
    val capabilityState: CapabilityState = emptyCapabilityState(null, PrinterProtocol.AUTO, false),
    val protocol: PrinterProtocol = PrinterProtocol.AUTO,
    val paperSource: PaperSource = PaperSource.AUTO,
    val copies: Int = 1,
    val orientation: PageOrientation = PageOrientation.PORTRAIT,
    // UNKNOWN until the user picks: nothing is chosen for them and nothing is reported.
    val paperSize: PaperSize = PaperSize.UNKNOWN,
    val quality: PrintQuality = PrintQuality.UNKNOWN,
    // AUTO, not MONO: nothing is chosen for the user and no colour claim is made until they pick.
    val colorMode: ColorMode = ColorMode.AUTO,
    // AUTO, not SIMPLEX: no sides attribute is sent until the user picks.
    val duplexMode: DuplexMode = DuplexMode.AUTO,
    // Blank until the user picks: no print-scaling attribute is sent and the printer decides. "Fit" was the
    // app choosing a mode nobody chose (fit versus actual is scaling down versus cropping).
    val scalingMode: String = "",
    val mediaType: String = "Auto",
    // 34.11 / 813: the finishing the user chose, in the printer's vocabulary. Blank until they choose:
    // no finishing is asked for, and a job that never asked is not recorded as one that did.
    val finishing: String = "",
    val useFrameworkPath: Boolean = false,
    val submission: SubmissionState = SubmissionState()
) {
    fun payload(traceId: String = ""): PrintPayload {
        return PrintPayload(
            protocol = protocol,
            paperSource = paperSource,
            copies = copies.coerceIn(1, 999),
            orientation = orientation,
            // A flow that got this far carries a choice, including a deliberate portrait.
            orientationWire = orientation.name,
            paperSize = paperSize,
            quality = quality,
            colorMode = colorMode,
            duplexMode = duplexMode,
            margins = "Normal",
            pageRange = pageSelection.pageRangeText.ifBlank { "All" },
            scalingMode = scalingMode,
            mediaType = mediaType,
            // 813: the setup's own choice travels with the payload, so a checkpoint written from the
            // payload keeps the finishing the person picked.
            finishing = finishing.ifBlank { null },
            requestTraceId = traceId
        )
    }
}

/**
 * STOPGAP, Kotlin only until the capability read moves to Rust. The one place scaling availability is decided,
 * from what the printer itself reported (print-scaling-supported), read through IppLayoutCapabilities.
 *  - Not IPP: UNKNOWN.
 *  - No evidence (no key, empty list, blank or unreadable JSON): UNKNOWN. Silence is never a yes.
 *  - Keywords reported but none has an engine name (only "auto"): UNKNOWN, not a refusal.
 *  - Reported "fit", "auto-fit" or "fill" (with or without "none"): LIMITED.
 *  - Reported only "none": UNSUPPORTED. The printer said so itself, which is evidence of absence.
 * Keywords (ippScalingKeywordsReported) win over the older mapped list (ippScalingsSupported).
 */
internal fun resolveScalingSupport(capabilitiesJson: String, isIpp: Boolean): OptionAvailability {
    if (!isIpp) return OptionAvailability.UNKNOWN
    val modes = IppLayoutCapabilities.storedScalings(capabilitiesJson) ?: return OptionAvailability.UNKNOWN
    // "fit" and "fill" are the modes where the printer scales the page. "actual" only says it can print
    // unscaled, which is not a choice, so a printer that reported only that stays UNSUPPORTED.
    return if (modes.any { it == "fit" || it == "fill" }) OptionAvailability.LIMITED else OptionAvailability.UNSUPPORTED
}

fun resolvePrintOptionSupport(
    printer: PrinterDevice?,
    protocol: PrinterProtocol,
    hasPdfPageSelection: Boolean
): PrintOptionSupport {
    if (printer == null) {
        return PrintOptionSupport(
            copies = OptionAvailability.UNKNOWN,
            paperSize = OptionAvailability.UNKNOWN,
            tray = OptionAvailability.UNKNOWN,
            duplex = OptionAvailability.UNKNOWN,
            color = OptionAvailability.UNKNOWN,
            quality = OptionAvailability.UNKNOWN,
            scaling = OptionAvailability.UNKNOWN,
            margins = OptionAvailability.UNKNOWN,
            pageRange = OptionAvailability.UNKNOWN
        )
    }
    val capabilityTruth = parseCapabilityAvailability(printer.capabilityTruth)
    val confirmed = capabilityTruth == CapabilityAvailability.AVAILABLE || capabilityTruth == CapabilityAvailability.LIMITED
    val protocolPath = printer.resolveRequestedProtocol(protocol)
    val paperSizesKnown = confirmed && resolvedPaperSizes(printer).isNotEmpty()
    // 6.13-6.18: the enum list alone calls a printer silent when it reported only a manual feed, a
    // third tray or a roll, because none of those has an enum value. The catalog reads the report
    // itself, so a printer that named a source is not treated as one that said nothing.
    val traysKnown = confirmed && (
        resolvedPaperSources(printer).any { it != PaperSource.AUTO } ||
            PaperSourceCatalog.choices(printer.capabilitiesJson, printer.supportedPaperSources)
                .any { it.wire.isNotEmpty() }
        )
    val qualitiesKnown = confirmed && resolvedQualities(printer).isNotEmpty()
    val duplexKnown = confirmed && resolvedDuplexModes(printer).any {
        it == DuplexMode.DUPLEX_LONG || it == DuplexMode.DUPLEX_SHORT
    }
    val colorKnown = confirmed && resolvedColorModes(printer).contains(ColorMode.COLOR)
    val copiesCapabilityHint = runCatching {
        val obj = org.json.JSONObject(printer.capabilitiesJson)
        when {
            obj.has("ippCopiesSupported") -> {
                if (!obj.optBoolean("ippCopiesSupported", false)) {
                    OptionAvailability.UNSUPPORTED
                } else {
                    val max = obj.optInt("ippCopiesSupportedMax", -1)
                    if (max in 0..1) OptionAvailability.LIMITED else OptionAvailability.AVAILABLE
                }
            }
            else -> if (confirmed) OptionAvailability.UNKNOWN else OptionAvailability.UNKNOWN
        }
    }.getOrDefault(OptionAvailability.UNKNOWN)

    fun ippOption(known: Boolean): OptionAvailability {
        return when {
            !confirmed -> OptionAvailability.UNKNOWN
            known && capabilityTruth == CapabilityAvailability.AVAILABLE -> OptionAvailability.AVAILABLE
            known -> OptionAvailability.LIMITED
            else -> OptionAvailability.UNKNOWN
        }
    }

    fun bestEffortOption(known: Boolean): OptionAvailability {
        return when {
            !confirmed -> OptionAvailability.UNKNOWN
            known -> OptionAvailability.LIMITED
            else -> OptionAvailability.UNKNOWN
        }
    }

    val copiesSupport = when (protocolPath) {
        PrinterProtocol.IPP -> {
            if (copiesCapabilityHint == OptionAvailability.UNKNOWN && confirmed) {
                OptionAvailability.LIMITED
            } else {
                copiesCapabilityHint
            }
        }
        PrinterProtocol.RAW, PrinterProtocol.LPD -> OptionAvailability.LIMITED
        PrinterProtocol.AUTO -> {
            if (printer.rawSupported || printer.lpdSupported || printer.ippSupported) {
                OptionAvailability.LIMITED
            } else {
                OptionAvailability.UNKNOWN
            }
        }
    }

    val paperSizeSupport = when (protocolPath) {
        PrinterProtocol.IPP -> ippOption(paperSizesKnown)
        PrinterProtocol.RAW -> bestEffortOption(paperSizesKnown)
        PrinterProtocol.LPD -> OptionAvailability.UNSUPPORTED
        PrinterProtocol.AUTO -> OptionAvailability.UNKNOWN
    }

    val traySupport = when (protocolPath) {
        PrinterProtocol.IPP -> ippOption(traysKnown)
        PrinterProtocol.RAW -> bestEffortOption(traysKnown)
        PrinterProtocol.LPD -> OptionAvailability.UNSUPPORTED
        PrinterProtocol.AUTO -> OptionAvailability.UNKNOWN
    }

    val duplexSupport = when (protocolPath) {
        PrinterProtocol.IPP -> ippOption(duplexKnown)
        PrinterProtocol.RAW -> bestEffortOption(duplexKnown)
        PrinterProtocol.LPD -> OptionAvailability.UNSUPPORTED
        PrinterProtocol.AUTO -> OptionAvailability.UNKNOWN
    }

    val colorSupport = when (protocolPath) {
        PrinterProtocol.IPP -> ippOption(colorKnown)
        PrinterProtocol.RAW -> bestEffortOption(colorKnown)
        PrinterProtocol.LPD -> OptionAvailability.UNSUPPORTED
        PrinterProtocol.AUTO -> OptionAvailability.UNKNOWN
    }

    val qualitySupport = when (protocolPath) {
        PrinterProtocol.IPP -> ippOption(qualitiesKnown)
        PrinterProtocol.RAW -> bestEffortOption(qualitiesKnown)
        PrinterProtocol.LPD -> OptionAvailability.UNSUPPORTED
        PrinterProtocol.AUTO -> OptionAvailability.UNKNOWN
    }

    return PrintOptionSupport(
        copies = copiesSupport,
        paperSize = paperSizeSupport,
        tray = traySupport,
        duplex = duplexSupport,
        color = colorSupport,
        quality = qualitySupport,
        // 6.20: the scaling picker exists for what this printer reported and for nothing else.
        // IppLayoutCapabilities.storedScalings returns null when the printer said nothing about
        // print-scaling-supported, so silence leaves the option unknown and unselectable instead of
        // offering fit/fill/actual to a printer that named none of them. Margins are not sent on any
        // path, so nothing was read about them either and they stay unknown for the same reason.
        scaling = resolveScalingSupport(printer.capabilitiesJson, protocolPath == PrinterProtocol.IPP),
        // 34.26: AVAILABLE only where the path honours a margin. The Android framework path applies it
        // (setMinMargins), so it is offered there. IPP can carry the number but nothing sends it yet,
        // so it stays UNKNOWN with the note that says so - a control that changes nothing is the same
        // lie as a fake value. The byte-only paths (RAW, LPD, USB, Bluetooth) have no attribute channel,
        // so they are UNSUPPORTED, and marginNote below carries the reason rather than a bare refusal.
        margins = MarginPolicy.availabilityFor(MarginPolicy.pathFor(protocolPath)),
        pageRange = if (hasPdfPageSelection) OptionAvailability.AVAILABLE else OptionAvailability.UNSUPPORTED,
        marginNote = MarginPolicy.noteFor(MarginPolicy.pathFor(protocolPath))
    )
}

/**
 * The one place that decides whether a capability answer permits a send. See
 * [CapabilityState.allowsSubmission] for why "not reported" is not a refusal.
 */
fun capabilityAllowsSubmission(truth: CapabilityAvailability): Boolean =
    truth != CapabilityAvailability.UNSUPPORTED

fun resolveCapabilityState(
    printer: PrinterDevice?,
    protocol: PrinterProtocol,
    hasPdfPageSelection: Boolean
): CapabilityState {
    val protocolOptions = buildList {
        add(PrinterProtocol.AUTO)
        if (printer != null) {
            addAll(printer.supportedProtocolsOrdered())
        }
    }.distinct()

    if (printer == null) return emptyCapabilityState(null, protocol, hasPdfPageSelection)

    val truth = parseCapabilityAvailability(printer.capabilityTruth)
    val confirmed = truth == CapabilityAvailability.AVAILABLE || truth == CapabilityAvailability.LIMITED
    val support = resolvePrintOptionSupport(printer, protocol, hasPdfPageSelection)
    val paperSources = resolvedPaperSources(printer)
    val paperSizes = resolvedPaperSizes(printer)
    val qualities = resolvedQualities(printer)
    val colorModes = resolvedColorModes(printer)
    val duplexModes = resolvedDuplexModes(printer)
    val mediaTypes = resolvedMediaTypes(printer)
    if (!confirmed) {
        val hintPaperSources = paperSources.distinct()
        val hintPaperSizes = paperSizes.distinct()
        val hintQualities = qualities.distinct()
        val hintColorModes = colorModes.distinct()
        val hintDuplexModes = duplexModes.distinct()
        val hintMediaTypes = mediaTypes.distinct()
        return CapabilityState(
            truth = truth,
            protocolOptions = protocolOptions,
            paperSources = listOf(PaperSource.AUTO),
            paperSizes = listOf(PaperSize.UNKNOWN),
            qualities = listOf(PrintQuality.UNKNOWN),
            colorModes = listOf(ColorMode.AUTO),
            duplexModes = listOf(DuplexMode.AUTO),
            mediaTypes = listOf("Auto"),
            support = support,
            hintPaperSources = hintPaperSources,
            hintPaperSizes = hintPaperSizes,
            hintQualities = hintQualities,
            hintColorModes = hintColorModes,
            hintDuplexModes = hintDuplexModes,
            hintMediaTypes = hintMediaTypes,
            source = if (
                hintPaperSources.isNotEmpty() ||
                hintPaperSizes.isNotEmpty() ||
                hintQualities.isNotEmpty() ||
                hintColorModes.isNotEmpty() ||
                hintDuplexModes.isNotEmpty() ||
                hintMediaTypes.isNotEmpty()
            ) {
                "قدرات الطابعة غير مؤكدة حاليًا، وأي قيم غير افتراضية تعتبر مؤشرات فقط."
            } else {
                "لا توجد قدرات مؤكدة بعد، لذلك المتاح فقط الإعدادات الآمنة الافتراضية."
            }
        )
    }

    return CapabilityState(
        truth = truth,
        protocolOptions = protocolOptions,
        paperSources = paperSources.ifEmpty { listOf(PaperSource.AUTO) },
        // AVAILABLE only says the printer answered something, not that it listed media: an empty
        // media list here is a normal state, and the only honest option is "printer default".
        paperSizes = paperSizes.ifEmpty { listOf(PaperSize.UNKNOWN) },
        qualities = qualities.ifEmpty { listOf(PrintQuality.UNKNOWN) },
        colorModes = colorModes.ifEmpty { listOf(ColorMode.AUTO) },
        duplexModes = duplexModes.ifEmpty { listOf(DuplexMode.AUTO) },
        mediaTypes = mediaTypes.ifEmpty { listOf("Auto") },
        support = support,
        source = "حقيقة القدرات مشتقة من البروتوكول: ${truth.label}."
    )
}

fun emptyCapabilityState(
    printer: PrinterDevice?,
    protocol: PrinterProtocol,
    hasPdfPageSelection: Boolean
): CapabilityState {
    return CapabilityState(
        truth = printer?.let { parseCapabilityAvailability(it.capabilityTruth) } ?: CapabilityAvailability.UNKNOWN,
        protocolOptions = listOf(PrinterProtocol.AUTO),
        paperSources = listOf(PaperSource.AUTO),
        paperSizes = listOf(PaperSize.UNKNOWN),
        qualities = listOf(PrintQuality.UNKNOWN),
        colorModes = listOf(ColorMode.AUTO),
        duplexModes = listOf(DuplexMode.AUTO),
        mediaTypes = listOf("Auto"),
        support = resolvePrintOptionSupport(printer, protocol, hasPdfPageSelection),
        source = "لا توجد بيانات مؤكدة لقدرات الطابعة."
    )
}

private fun parseMediaTypes(value: String): List<String> {
    return value
        .split(',')
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
}

fun parseCapabilityArray(capabilitiesJson: String, vararg keys: String): List<String> {
    val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return emptyList()
    return keys.firstNotNullOfOrNull { key ->
        when (val value = obj.opt(key)) {
            is JSONArray -> buildList {
                for (index in 0 until value.length()) {
                    val item = value.optString(index).trim()
                    if (item.isNotBlank()) add(item)
                }
            }.takeIf { it.isNotEmpty() }
            is String -> value.split(',').map { it.trim() }.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
            else -> null
        }
    }.orEmpty()
}

private fun resolvedPaperSources(printer: PrinterDevice): List<PaperSource> {
    val direct = parsePaperSources(printer.supportedPaperSources).distinct()
    if (direct.isNotEmpty()) return direct
    return parseCapabilityArray(
        printer.capabilitiesJson,
        "trays",
        "paperSources",
        "media-source-supported",
        "mediaSourceSupported"
    ).mapNotNull { token ->
        when (val t = token.trim().lowercase(Locale.US)) {
            "auto", "automatic", "default" -> PaperSource.AUTO
            "tray1", "tray-1", "main", "upper" -> PaperSource.TRAY1
            "tray2", "tray-2", "lower", "secondary" -> PaperSource.TRAY2
            // 6.16: the manual feed is its own source. Folding it into MP is what showed a manual
            // feed as a multipurpose tray; bypass and multipurpose are one feed under two vendor
            // names, and that folding is Rust's decision (ipp_extractor.rs:466-482).
            "manual" -> PaperSource.MANUAL
            // "multipurpose" is the token vendors actually send, and the catalog already reads it as
            // the multipurpose tray (PaperSourceCatalog.kindOfKeyword); dropping it here left a printer
            // that reported it with no MP in its state at all.
            "mp", "bypass", "multi-purpose", "multipurpose" -> PaperSource.MP
            else -> when {
                t.contains("tray1") || t.contains("tray-1") || t.contains("main") || t.contains("upper") -> PaperSource.TRAY1
                t.contains("tray2") || t.contains("tray-2") || t.contains("lower") || t.contains("secondary") -> PaperSource.TRAY2
                t.contains("manual") -> PaperSource.MANUAL
                t.contains("bypass") || t.contains("multi-purpose") || t.contains("multipurpose") -> PaperSource.MP
                else -> null
            }
        }
    }.distinct()
}

private fun resolvedPaperSizes(printer: PrinterDevice): List<PaperSize> {
    val direct = parsePaperSizes(printer.supportedPaperSizes).distinct()
    if (direct.isNotEmpty()) return direct
    return parseCapabilityArray(printer.capabilitiesJson, "paperSizes", "media-supported", "mediaSizes")
        .mapNotNull { token -> paperSizeFromReportedToken(token) }
        .distinct()
}

private fun resolvedQualities(printer: PrinterDevice): List<PrintQuality> {
    val direct = parseQualities(printer.supportedQualities).distinct()
    if (direct.isNotEmpty()) return direct
    return parseCapabilityArray(printer.capabilitiesJson, "qualityModes", "print-quality-supported", "qualities")
        .mapNotNull { token ->
            val t = token.trim().lowercase(Locale.US)
            when {
                t.contains("draft") || t == "3" -> PrintQuality.DRAFT
                t.contains("high") || t.contains("best") || t == "5" -> PrintQuality.HIGH
                t.contains("normal") || t.contains("standard") || t == "4" -> PrintQuality.NORMAL
                else -> null
            }
        }
        .distinct()
}

private fun resolvedColorModes(printer: PrinterDevice): List<ColorMode> {
    val direct = parseColorModes(printer.supportedColorModes).distinct()
    if (direct.isNotEmpty()) return direct
    return parseCapabilityArray(printer.capabilitiesJson, "colorModes", "print-color-mode-supported")
        .mapNotNull { token ->
            val t = token.trim().lowercase(Locale.US)
            when {
                t.contains("mono") || t.contains("grayscale") || t.contains("black") -> ColorMode.MONO
                t.contains("color") -> ColorMode.COLOR
                t.contains("auto") -> ColorMode.AUTO
                else -> null
            }
        }
        .distinct()
}

private fun resolvedDuplexModes(printer: PrinterDevice): List<DuplexMode> {
    val direct = parseDuplexModes(printer.supportedDuplexModes).distinct()
    if (direct.isNotEmpty()) return direct
    return parseCapabilityArray(printer.capabilitiesJson, "duplexModes", "sides-supported")
        .mapNotNull { token ->
            val t = token.trim().lowercase(Locale.US)
            when {
                t.contains("one-sided") || t.contains("simplex") || t.contains("off") -> DuplexMode.SIMPLEX
                t.contains("two-sided-long-edge") || t.contains("duplex_long") || t.contains("long") -> DuplexMode.DUPLEX_LONG
                t.contains("two-sided-short-edge") || t.contains("duplex_short") || t.contains("short") -> DuplexMode.DUPLEX_SHORT
                t.contains("auto") -> DuplexMode.AUTO
                else -> null
            }
        }
        .distinct()
}

private fun resolvedMediaTypes(printer: PrinterDevice): List<String> {
    val direct = parseMediaTypes(printer.supportedMediaTypes).distinct()
    if (direct.isNotEmpty()) return direct
    return parseCapabilityArray(printer.capabilitiesJson, "mediaTypes", "media-type-supported")
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
}

private fun optionCanBeClaimedHonored(availability: OptionAvailability, executionPath: PrintExecutionPath): Boolean {
    if (executionPath == PrintExecutionPath.ANDROID_FRAMEWORK) return false
    return availability.isSelectable()
}

fun enforceCanonicalPayload(
    requestedPayload: PrintPayload,
    support: PrintOptionSupport,
    executionPath: PrintExecutionPath
): CanonicalPayloadPlan {
    val limitations = mutableListOf<String>()
    val frameworkManaged = executionPath == PrintExecutionPath.ANDROID_FRAMEWORK

    val normalizedCopies = when {
        frameworkManaged -> {
            if (requestedPayload.copies != 1) {
                limitations += "عدد النسخ يُدار من نافذة طباعة أندرويد في وضع النظام."
            }
            1
        }
        support.copies.isSelectable() -> requestedPayload.copies.coerceIn(1, 999)
        else -> {
            if (requestedPayload.copies != 1) {
                limitations += "عدد النسخ غير متاح في هذا المسار؛ سيتم إرسال نسخة واحدة."
            }
            1
        }
    }

    val normalizedPaperSource = when {
        frameworkManaged -> {
            if (requestedPayload.paperSource != PaperSource.AUTO) {
                limitations += "اختيار الدرج يُدار من نافذة طباعة أندرويد في وضع النظام."
            }
            PaperSource.AUTO
        }
        support.tray.isSelectable() -> requestedPayload.paperSource
        else -> {
            if (requestedPayload.paperSource != PaperSource.AUTO) {
                limitations += "اختيار الدرج غير متاح في هذا المسار؛ سيتم الإرسال بوضع المصدر التلقائي."
            }
            PaperSource.AUTO
        }
    }

    // 6.13-6.18: the wire value is normalized with the enum, never instead of it. A choice this path
    // cannot carry is cleared and said out loud; leaving it in the payload while the enum says AUTO
    // is how a manual feed used to be replaced by the automatic source without a word.
    val normalizedPaperSourceWire = when {
        frameworkManaged -> {
            if (requestedPayload.paperSourceWire.isNotBlank()) {
                limitations += "اختيار الدرج يُدار من نافذة طباعة أندرويد في وضع النظام."
            }
            ""
        }
        support.tray.isSelectable() -> requestedPayload.paperSourceWire
        else -> {
            if (requestedPayload.paperSourceWire.isNotBlank()) {
                limitations += "اختيار الدرج غير متاح في هذا المسار؛ سيتم الإرسال بوضع المصدر التلقائي."
            }
            ""
        }
    }

    // Not selectable is not the same as unsupported. UNKNOWN (the printer reported nothing) keeps
    // what the user asked for, sent as a labelled request; UNKNOWN stays UNKNOWN and is omitted.
    // UNSUPPORTED (this path cannot carry it) sends nothing. A4 / NORMAL are never filled in.
    val normalizedPaperSize = when {
        frameworkManaged -> requestedPayload.paperSize
        support.paperSize.isSelectable() -> requestedPayload.paperSize
        support.paperSize == OptionAvailability.UNKNOWN -> {
            if (requestedPayload.paperSize != PaperSize.UNKNOWN) {
                limitations += "الطابعة لم تُبلّغ عن مقاسات الورق؛ سيتم طلب المقاس الذي اخترته (${requestedPayload.paperSize.label}) منها."
            }
            requestedPayload.paperSize
        }
        else -> {
            if (requestedPayload.paperSize != PaperSize.UNKNOWN) {
                limitations += "مقاس الورق غير متاح في هذا المسار؛ ستستخدم الطابعة مقاسها الافتراضي."
            }
            PaperSize.UNKNOWN
        }
    }

    val normalizedQuality = when {
        frameworkManaged -> requestedPayload.quality
        support.quality.isSelectable() -> requestedPayload.quality
        support.quality == OptionAvailability.UNKNOWN -> {
            if (requestedPayload.quality != PrintQuality.UNKNOWN) {
                limitations += "الطابعة لم تُبلّغ عن مستويات الجودة؛ سيتم طلب الجودة التي اخترتها (${requestedPayload.quality.label}) منها."
            }
            requestedPayload.quality
        }
        else -> {
            if (requestedPayload.quality != PrintQuality.UNKNOWN) {
                limitations += "الجودة غير متاحة في هذا المسار؛ ستستخدم الطابعة جودتها الافتراضية."
            }
            PrintQuality.UNKNOWN
        }
    }

    val normalizedColor = when {
        frameworkManaged -> requestedPayload.colorMode
        support.color.isSelectable() -> requestedPayload.colorMode
        else -> {
            if (requestedPayload.colorMode != ColorMode.AUTO) {
                limitations += "وضع الألوان غير متاح في هذا المسار؛ سيتم الإرسال بوضع الألوان التلقائي."
            }
            ColorMode.AUTO
        }
    }

    val normalizedDuplex = when {
        frameworkManaged -> requestedPayload.duplexMode
        support.duplex.isSelectable() -> requestedPayload.duplexMode
        else -> {
            // The printer never reported duplex, so the app does not pick one-sided for it: AUTO
            // sends no sides attribute and the device uses its own default. SIMPLEX is the app's
            // default request, so only a two-sided request is worth telling the user about.
            if (requestedPayload.duplexMode == DuplexMode.DUPLEX_LONG ||
                requestedPayload.duplexMode == DuplexMode.DUPLEX_SHORT
            ) {
                limitations += "الطباعة على الوجهين غير متاحة في هذا المسار؛ سيتم الإرسال بإعداد الطابعة الافتراضي."
            }
            DuplexMode.AUTO
        }
    }

    // Blank is not missing data, it is the absence of a choice: nobody asked. A blank request stays blank in
    // every branch, so "Fit" is never written for a user who picked nothing. Where scaling is not selectable
    // (UNKNOWN, UNSUPPORTED, RAW/LPD, where print-scaling is never sent) nothing is sent either, and the
    // user is told when they had picked something.
    val normalizedScaling = when {
        frameworkManaged -> requestedPayload.scalingMode
        support.scaling.isSelectable() -> requestedPayload.scalingMode
        else -> {
            if (requestedPayload.scalingMode.isNotBlank()) {
                limitations += "التحجيم غير متاح في هذا المسار؛ لن يُرسل أي إعداد تحجيم."
            }
            ""
        }
    }

    val normalizedPageRange = when {
        support.pageRange.isSelectable() -> requestedPayload.pageRange.ifBlank { "All" }
        else -> {
            if (!requestedPayload.pageRange.equals("All", true) && requestedPayload.pageRange.isNotBlank()) {
                limitations += "نطاق الصفحات غير متاح لهذا المصدر؛ سيتم إرسال كل الصفحات."
            }
            "All"
        }
    }

    val normalized = requestedPayload.copy(
        copies = normalizedCopies,
        paperSource = normalizedPaperSource,
        paperSourceWire = normalizedPaperSourceWire,
        paperSize = normalizedPaperSize,
        quality = normalizedQuality,
        colorMode = normalizedColor,
        duplexMode = normalizedDuplex,
        scalingMode = normalizedScaling,
        pageRange = normalizedPageRange
    )

    return CanonicalPayloadPlan(
        payload = normalized,
        honoring = CanonicalOptionHonoring(
            copies = optionCanBeClaimedHonored(support.copies, executionPath),
            paperSize = optionCanBeClaimedHonored(support.paperSize, executionPath),
            tray = optionCanBeClaimedHonored(support.tray, executionPath),
            duplex = optionCanBeClaimedHonored(support.duplex, executionPath),
            color = optionCanBeClaimedHonored(support.color, executionPath),
            quality = optionCanBeClaimedHonored(support.quality, executionPath),
            scaling = optionCanBeClaimedHonored(support.scaling, executionPath),
            pageRange = support.pageRange.isSelectable()
        ),
        limitations = limitations.distinct()
    )
}

fun buildCanonicalPrintPlan(
    printer: PrinterDevice,
    selectedProtocol: PrinterProtocol,
    requestedPayload: PrintPayload,
    executionPath: PrintExecutionPath,
    sourceUris: List<Uri>,
    selectedPages: Set<Int>,
    totalPages: Int,
    pageRangeText: String,
    support: PrintOptionSupport = resolvePrintOptionSupport(
        printer = printer,
        protocol = selectedProtocol,
        hasPdfPageSelection = totalPages > 0
    ),
    preparedDocuments: List<CanonicalPreparedDocument> = emptyList(),
    requestId: String = "JOB-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}",
    /** 30.2 stage B: see [CanonicalPrintPlan.neededConfirmation] and [CanonicalPrintPlan.confirmed]. */
    neededConfirmation: Boolean = false,
    confirmed: Boolean = false
): CanonicalPrintPlan {
    val resolvedProtocol = printer.resolveRequestedProtocol(selectedProtocol)
    val resolvedSupport = if (selectedProtocol == PrinterProtocol.AUTO && resolvedProtocol != PrinterProtocol.AUTO) {
        resolvePrintOptionSupport(
            printer = printer,
            protocol = resolvedProtocol,
            hasPdfPageSelection = totalPages > 0
        )
    } else {
        support
    }
    val normalizedRequested = requestedPayload.copy(
        protocol = resolvedProtocol,
        pageRange = pageRangeText.ifBlank { requestedPayload.pageRange.ifBlank { "All" } },
        requestTraceId = requestId
    )
    val effective = enforceCanonicalPayload(normalizedRequested, resolvedSupport, executionPath)
    val warnings = mutableListOf<String>()
    if (resolvedSupport.copies == OptionAvailability.LIMITED && executionPath != PrintExecutionPath.ANDROID_FRAMEWORK) {
        warnings += "عدد النسخ سيُنفذ بإرسال متكرر مضبوط في هذا المسار."
    }
    if (resolvedSupport.tray == OptionAvailability.UNKNOWN) {
        warnings += "قدرة اختيار الدرج غير معروفة لمسار هذه الطابعة."
    }
    if (selectedProtocol == PrinterProtocol.AUTO && resolvedProtocol != PrinterProtocol.AUTO) {
        // What decided it: IPP when the printer has an IPP endpoint (confirmed or only hinted);
        // RAW or LPD only when it has none. It is not a capability-truth decision.
        warnings += if (resolvedProtocol == PrinterProtocol.IPP) {
            "اختار الوضع التلقائي ${resolvedProtocol.label} لأن للطابعة نقطة IPP؛ لا يُختار RAW أو LPD تلقائيًا إلا إذا لم تكن لها نقطة IPP."
        } else {
            "اختار الوضع التلقائي ${resolvedProtocol.label} لأنه لا توجد للطابعة نقطة IPP. هذا المسار غير مشفّر."
        }
    }
    return CanonicalPrintPlan(
        requestId = requestId,
        printerId = printer.id,
        executionPath = executionPath,
        selectedProtocol = resolvedProtocol,
        sourceUris = sourceUris,
        preparedDocuments = preparedDocuments,
        selectedPages = selectedPages,
        totalPages = totalPages,
        pageRangeText = normalizedRequested.pageRange,
        requestedPayload = normalizedRequested,
        effectivePayload = effective.payload,
        support = resolvedSupport,
        honoring = effective.honoring,
        limitations = effective.limitations,
        warnings = warnings.distinct(),
        neededConfirmation = neededConfirmation,
        confirmed = confirmed
    )
}
