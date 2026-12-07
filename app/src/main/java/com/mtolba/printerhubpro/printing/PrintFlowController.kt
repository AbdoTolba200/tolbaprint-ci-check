package com.mtolba.printerhubpro.printing

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mtolba.printerhubpro.brain.BrainFacts
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainRouter
import com.mtolba.printerhubpro.brain.LocalText
import com.mtolba.printerhubpro.brain.LocalTextRequest
import com.mtolba.printerhubpro.brain.PrintHistorySource
import com.mtolba.printerhubpro.brain.SettingsProposal
import com.mtolba.printerhubpro.brain.printFlowGate
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.resolveAutoProtocol
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.model.safeProtocol
import com.mtolba.printerhubpro.model.supportedProtocolsOrdered
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PrintFlowController(
    initialPrinter: PrinterDevice?,
    initialSettings: AppSettings
) {
    private var settings: AppSettings = initialSettings
    private var documentLoadVersion: Long = 0L

    var state by mutableStateOf(PrintSetupState(printer = initialPrinter))
        private set

    val sourceUris: List<Uri>
        get() = state.documentInput.uris

    init {
        selectPrinter(initialPrinter)
    }

    fun updateSettings(value: AppSettings) {
        settings = value
    }

    fun selectPrinter(printer: PrinterDevice?) {
        val samePrinter = state.printer?.id == printer?.id
        val protocolOptions = supportedProtocols(printer)
        val currentProtocol = when {
            samePrinter && state.protocol in protocolOptions -> state.protocol
            else -> preferredProtocol(printer)
        }
        val caps = resolveCapabilityState(
            printer = printer,
            protocol = currentProtocol,
            hasPdfPageSelection = state.pageSelection.hasPageSelection
        )
        state = state.copy(
            printer = printer,
            capabilityState = caps,
            protocol = currentProtocol,
            paperSource = chooseOption(state.paperSource, caps.paperSources, PaperSource.AUTO),
            paperSize = resolvePaperSize(state.paperSize, caps.paperSizes, printer),
            quality = chooseOption(state.quality, caps.qualities, PrintQuality.UNKNOWN),
            colorMode = chooseOption(state.colorMode, caps.colorModes, ColorMode.AUTO),
            duplexMode = chooseOption(state.duplexMode, caps.duplexModes, DuplexMode.AUTO),
            mediaType = chooseMedia(state.mediaType, caps.mediaTypes),
            copies = if (caps.support.copies.isSelectable()) state.copies.coerceIn(1, 999) else 1
        )
    }

    suspend fun loadDocuments(context: Context, uris: List<Uri>) {
        val loadVersion = ++documentLoadVersion
        val quickNames = uris.map { uri ->
            uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "مستند" } ?: "مستند"
        }
        state = state.copy(
            documentInput = PrintDocumentInputState(uris = uris),
            documentPreview = DocumentPreviewState(
                kind = if (uris.isEmpty()) PreviewKind.NONE else PreviewKind.FILE_SUMMARY,
                loading = true,
                message = if (uris.isEmpty()) "لم يتم اختيار مستند" else "جارٍ تجهيز المعاينة...",
                fileNames = quickNames
            ),
            pageSelection = PageSelectionState()
        )

        val result = runCatching {
            withContext(Dispatchers.IO) {
                val metas = uris.map { PrintDocumentHelper.readFileMeta(context, it) }
                val preview = when {
                    uris.isEmpty() -> DocumentPreviewState(
                        kind = PreviewKind.NONE,
                        message = "اختر ملف PDF أو صورة أو مستند قبل الطباعة."
                    )
                    uris.size == 1 && metas.firstOrNull()?.let { PrintDocumentHelper.isPdf(it) } == true -> {
                        val pageCount = PrintDocumentHelper.getPdfPageCount(context, uris.first()) ?: 0
                        if (pageCount > 0) {
                            DocumentPreviewState(
                                kind = PreviewKind.PDF_SINGLE,
                                totalPages = pageCount,
                                message = "معاينة PDF جاهزة.",
                                fileNames = metas.map { it.displayName }
                            )
                        } else {
                            DocumentPreviewState(
                                kind = PreviewKind.UNSUPPORTED,
                                message = "معاينة PDF غير مدعومة لهذا الملف أو المصدر.",
                                fileNames = metas.map { it.displayName }
                            )
                        }
                    }
                    uris.size == 1 -> DocumentPreviewState(
                        kind = PreviewKind.FILE_SUMMARY,
                        message = "المعاينة غير متاحة لهذا النوع من الملفات، لكن يمكن طباعة الملف كاملًا.",
                        fileNames = metas.map { it.displayName }
                    )
                    else -> DocumentPreviewState(
                        kind = PreviewKind.FILE_SUMMARY,
                        message = "سيتم طباعة الملفات المتعددة كمستندات كاملة منفصلة. اختيار الصفحات متاح لملف PDF واحد فقط في كل مرة.",
                        fileNames = metas.map { it.displayName }
                    )
                }
                val selection = if (preview.kind == PreviewKind.PDF_SINGLE && preview.totalPages > 0) {
                    PageSelectionState(
                        totalPages = preview.totalPages,
                        selectedPages = (1..preview.totalPages).toSet(),
                        pageRangeText = "All"
                    )
                } else {
                    PageSelectionState(pageRangeText = "All")
                }
                Pair(preview, selection)
            }
        }

        if (loadVersion != documentLoadVersion) return

        val (preview, selection) = result.getOrElse {
            val failedPreview = DocumentPreviewState(
                kind = PreviewKind.UNSUPPORTED,
                message = "تعذر تجهيز المعاينة: ${it.message ?: "خطأ غير معروف"}"
            )
            failedPreview to PageSelectionState(pageRangeText = "All")
        }
        val caps = resolveCapabilityState(state.printer, state.protocol, selection.hasPageSelection)
        state = state.copy(
            documentInput = PrintDocumentInputState(
                uris = uris,
                isSinglePdf = preview.kind == PreviewKind.PDF_SINGLE,
                totalPages = selection.totalPages,
                selectedPages = selection.selectedPages
            ),
            documentPreview = preview,
            pageSelection = selection,
            capabilityState = caps
        )
    }

    fun setProtocol(value: PrinterProtocol) {
        if (value !in state.capabilityState.protocolOptions) return
        val caps = resolveCapabilityState(state.printer, value, state.pageSelection.hasPageSelection)
        state = state.copy(
            protocol = value,
            capabilityState = caps,
            paperSource = chooseOption(state.paperSource, caps.paperSources, PaperSource.AUTO),
            paperSize = resolvePaperSize(state.paperSize, caps.paperSizes, state.printer),
            quality = chooseOption(state.quality, caps.qualities, PrintQuality.UNKNOWN),
            colorMode = chooseOption(state.colorMode, caps.colorModes, ColorMode.AUTO),
            duplexMode = chooseOption(state.duplexMode, caps.duplexModes, DuplexMode.AUTO),
            mediaType = chooseMedia(state.mediaType, caps.mediaTypes),
            copies = if (caps.support.copies.isSelectable()) state.copies.coerceIn(1, 999) else 1
        )
    }

    fun setPaperSource(value: PaperSource) {
        if (!state.capabilityState.support.tray.isSelectable()) return
        if (value !in state.capabilityState.paperSources) return
        state = state.copy(paperSource = value)
    }

    fun setPaperSize(value: PaperSize) {
        if (!state.capabilityState.support.paperSize.isSelectable()) return
        if (value !in state.capabilityState.paperSizes) return
        state = state.copy(paperSize = value)
    }

    fun setQuality(value: PrintQuality) {
        if (!state.capabilityState.support.quality.isSelectable()) return
        if (value !in state.capabilityState.qualities) return
        state = state.copy(quality = value)
    }

    fun setColorMode(value: ColorMode) {
        if (!state.capabilityState.support.color.isSelectable()) return
        if (value !in state.capabilityState.colorModes) return
        state = state.copy(colorMode = value)
    }

    fun setDuplexMode(value: DuplexMode) {
        if (!state.capabilityState.support.duplex.isSelectable()) return
        if (value !in state.capabilityState.duplexModes) return
        state = state.copy(duplexMode = value)
    }

    fun setCopies(value: String) {
        if (!state.capabilityState.support.copies.isSelectable()) {
            state = state.copy(copies = 1)
            return
        }
        if (value.isBlank()) {
            state = state.copy(copies = 1)
            return
        }
        val parsed = value.toIntOrNull() ?: return
        state = state.copy(copies = parsed.coerceIn(1, 999))
    }

    fun setScaling(value: String) {
        state = state.copy(scalingMode = value)
    }

    fun setMediaType(value: String) {
        val normalized = value.ifBlank { "Auto" }
        if (normalized !in state.capabilityState.mediaTypes) return
        state = state.copy(mediaType = normalized)
    }

    fun setUseFramework(value: Boolean) {
        state = state.copy(useFrameworkPath = value)
    }

    fun selectAllPages() {
        val selection = state.pageSelection
        if (!selection.hasPageSelection) return
        applyPageSelection(
            selection.copy(
                selectedPages = (1..selection.totalPages).toSet(),
                pageRangeText = "All",
                error = null
            )
        )
    }

    fun clearPageSelection() {
        val selection = state.pageSelection
        if (!selection.hasPageSelection) return
        applyPageSelection(
            selection.copy(
                selectedPages = emptySet(),
                pageRangeText = "",
                error = "اختر صفحة واحدة على الأقل."
            )
        )
    }

    fun togglePage(page: Int) {
        val selection = state.pageSelection
        if (page !in 1..selection.totalPages) return
        val updated = selection.selectedPages.toMutableSet().apply {
            if (!add(page)) remove(page)
        }
        val error = if (updated.isEmpty()) "اختر صفحة واحدة على الأقل." else null
        applyPageSelection(
            selection.copy(
                selectedPages = updated,
                pageRangeText = PrintDocumentHelper.compressPagesToRange(updated, selection.totalPages),
                error = error
            )
        )
    }

    fun setPageRange(value: String) {
        val selection = state.pageSelection
        if (!selection.hasPageSelection) {
            applyPageSelection(selection.copy(pageRangeText = value.ifBlank { "All" }, error = null))
            return
        }
        val parsed = PrintDocumentHelper.parsePageRange(value, selection.totalPages)
        if (parsed.error != null) {
            applyPageSelection(
                selection.copy(
                    pageRangeText = value,
                    selectedPages = selection.selectedPages,
                    error = parsed.error
                )
            )
        } else {
            val normalizedRange = PrintDocumentHelper.compressPagesToRange(parsed.pages, selection.totalPages).ifBlank { "All" }
            applyPageSelection(
                selection.copy(
                    pageRangeText = normalizedRange,
                    selectedPages = parsed.pages,
                    error = null
                )
            )
        }
    }

    fun markSubmissionStarted(requestId: String) {
        // 37.5: the journey begins here, at the one moment that carries the request id every later step is
        // looked up by. The line says which printer the user's submit was aimed at.
        PrintJourney.record(
            correlationId = requestId,
            step = JourneyLog.Step.UI_SELECTION,
            outcome = "submit",
            printerId = state.printer?.id
        )
        state = state.copy(
            submission = SubmissionState(
                busy = true,
                lastRequestId = requestId,
                lastError = null
            )
        )
    }

    fun markSubmissionCompleted(requestId: String, error: String?) {
        // 37.5: the journey's last line - what the screen was told, and nothing the flow does not know.
        PrintJourney.record(
            correlationId = requestId,
            step = JourneyLog.Step.UI_RESPONSE,
            outcome = if (error.isNullOrBlank()) "ok" else "failed",
            printerId = state.printer?.id,
            detail = error
        )
        state = state.copy(
            submission = SubmissionState(
                busy = false,
                lastRequestId = requestId,
                lastError = error?.takeIf { it.isNotBlank() }
            )
        )
    }

    fun canSubmit(): Boolean {
        val printer = state.printer ?: return false
        if (!state.documentInput.hasDocuments) return false
        if (!state.pageSelection.canSubmit) return false
        if (state.submission.busy) return false
        return printer.rawSupported || printer.ippSupported || printer.lpdSupported || state.useFrameworkPath
    }

    fun effectivePlan(useFrameworkPath: Boolean = state.useFrameworkPath): CanonicalPayloadPlan {
        val resolvedProtocol = state.printer?.resolveRequestedProtocol(state.protocol) ?: state.protocol
        val requested = state.payload(traceId = "").copy(
            protocol = resolvedProtocol,
            pageRange = state.pageSelection.pageRangeText.ifBlank { "All" }
        )
        val path = if (useFrameworkPath) PrintExecutionPath.ANDROID_FRAMEWORK else PrintExecutionPath.DIRECT_BACKEND
        val support = resolvePrintOptionSupport(
            printer = state.printer,
            protocol = resolvedProtocol,
            hasPdfPageSelection = state.pageSelection.hasPageSelection
        )
        return enforceCanonicalPayload(
            requestedPayload = requested,
            support = support,
            executionPath = path
        )
    }

    fun previewCanonicalPlan(useFrameworkPath: Boolean = state.useFrameworkPath): CanonicalPrintPlan? {
        val printer = state.printer ?: return null
        val requested = state.payload(traceId = "PREVIEW").copy(
            protocol = state.protocol,
            pageRange = state.pageSelection.pageRangeText.ifBlank { "All" }
        )
        val path = if (useFrameworkPath) PrintExecutionPath.ANDROID_FRAMEWORK else PrintExecutionPath.DIRECT_BACKEND
        return buildCanonicalPrintPlan(
            printer = printer,
            selectedProtocol = state.protocol,
            requestedPayload = requested,
            executionPath = path,
            sourceUris = state.documentInput.uris,
            selectedPages = state.pageSelection.selectedPages,
            totalPages = state.pageSelection.totalPages,
            pageRangeText = state.pageSelection.pageRangeText.ifBlank { "All" },
            support = state.capabilityState.support,
            requestId = requested.requestTraceId
        )
    }

    fun buildCanonicalPlan(useFrameworkPath: Boolean = state.useFrameworkPath): CanonicalPrintPlan? {
        val printer = state.printer ?: return null
        if (!canSubmit()) return null
        val requestId = "UI_PRINT-${System.currentTimeMillis()}-${java.util.UUID.randomUUID().toString().take(8)}"
        val requested = state.payload(traceId = requestId).copy(
            protocol = state.protocol,
            pageRange = state.pageSelection.pageRangeText.ifBlank { "All" }
        )
        val path = if (useFrameworkPath) PrintExecutionPath.ANDROID_FRAMEWORK else PrintExecutionPath.DIRECT_BACKEND
        return buildCanonicalPrintPlan(
            printer = printer,
            selectedProtocol = state.protocol,
            requestedPayload = requested,
            executionPath = path,
            sourceUris = state.documentInput.uris,
            selectedPages = state.pageSelection.selectedPages,
            totalPages = state.pageSelection.totalPages,
            pageRangeText = state.pageSelection.pageRangeText.ifBlank { "All" },
            support = state.capabilityState.support,
            requestId = requestId
        )
    }

    /**
     * Asks the decision layer for default settings. Returns a proposal only: nothing is applied and
     * nothing is submitted. Every answer has already passed PresetValidator and enforceCanonicalPayload
     * inside the router gate. Runs off the main thread. A failing history source means "no history",
     * not an error, so the rules still answer. Returns null when there is no printer or the printer
     * changed while waiting. The proposal carries its own baseline, so concurrent calls do not mix.
     */
    suspend fun suggestSettings(router: BrainRouter, history: PrintHistorySource): SettingsProposal? {
        val snapshot = state
        val printer = snapshot.printer ?: return null
        val baseline = BrainFacts.current(snapshot)
        val printerFacts = BrainFacts.printer(printer)
        val docFacts = BrainFacts.doc(snapshot)
        val path = if (snapshot.useFrameworkPath) PrintExecutionPath.ANDROID_FRAMEWORK else PrintExecutionPath.DIRECT_BACKEND
        val gate = printFlowGate(snapshot.capabilityState.support, path)
        val proposal = withContext(Dispatchers.Default) {
            val past = try {
                history.recent(printer.id, 60)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val request = BrainRequest.SuggestSettings(
                printer = printerFacts,
                doc = docFacts,
                history = past,
                current = baseline
            )
            val result = router.route(request, gate) as? BrainResult.Settings ?: return@withContext null
            SettingsProposal(request, result, baseline)
        } ?: return null
        if (state.printer?.id != printer.id) return null
        return proposal
    }

    /**
     * Reads a short typed print request ("بالألوان على الوجهين", "3 copies b&w") on this device only.
     * The text and the optional OCR snippet go to BrainRouter.routeTextOrAsk, which has no cloud path.
     * An ask is not a proposal: it is the question the panel puts to the user, so nothing is returned
     * here and nothing is applied.
     * Returns a proposal under the same rules as [suggestSettings]. Do not log the text.
     */
    suspend fun interpretRequestText(
        router: BrainRouter,
        requestText: LocalText,
        ocrSnippet: LocalText? = null
    ): SettingsProposal? {
        val snapshot = state
        val printer = snapshot.printer ?: return null
        val baseline = BrainFacts.current(snapshot)
        val request = LocalTextRequest(
            printer = BrainFacts.printer(printer),
            doc = BrainFacts.doc(snapshot),
            current = baseline,
            text = requestText,
            ocrSnippet = ocrSnippet
        )
        val path = if (snapshot.useFrameworkPath) PrintExecutionPath.ANDROID_FRAMEWORK else PrintExecutionPath.DIRECT_BACKEND
        val gate = printFlowGate(snapshot.capabilityState.support, path)
        val result = withContext(Dispatchers.Default) { router.routeTextOrAsk(request, gate) }
        if (state.printer?.id != printer.id) return null
        val settings = result as? BrainResult.Settings ?: return null
        return SettingsProposal(request.structuredRequest(), settings, baseline)
    }

    /**
     * Applies a proposal through the normal setters, which refuse anything outside the printer's
     * capabilities. A field the user changed since the request is left alone. Does nothing if the
     * printer is no longer the one the proposal was made for.
     */
    fun applySuggestion(proposal: SettingsProposal) {
        if (state.printer?.id != proposal.request.printer.id) return
        if (proposal.result.meta.confidence <= 0f) return
        val baseline = proposal.baseline
        val s = proposal.result.suggestion
        if (state.paperSource == baseline.paperSource) setPaperSource(s.paperSource)
        if (state.paperSize == baseline.paperSize) setPaperSize(s.paperSize)
        if (state.quality == baseline.quality) setQuality(s.quality)
        if (state.colorMode == baseline.colorMode) setColorMode(s.colorMode)
        if (state.duplexMode == baseline.duplexMode) setDuplexMode(s.duplexMode)
        if (state.copies == baseline.copies) setCopies(s.copies.toString())
    }

    private fun applyPageSelection(selection: PageSelectionState) {
        val caps = resolveCapabilityState(state.printer, state.protocol, selection.hasPageSelection)
        state = state.copy(
            pageSelection = selection,
            documentInput = state.documentInput.copy(
                totalPages = selection.totalPages,
                selectedPages = selection.selectedPages
            ),
            capabilityState = caps
        )
    }

    private fun supportedProtocols(printer: PrinterDevice?): List<PrinterProtocol> {
        if (printer == null) return listOf(PrinterProtocol.AUTO)
        return listOf(PrinterProtocol.AUTO) + printer.supportedProtocolsOrdered()
    }

    /**
     * Spec 8.30: the setup starts on the size this app already chose, except where that choice was
     * "the first size the printer listed" - there the printer's own reported default takes over,
     * and only there is a size ever called the printer's default. A printer that reported none
     * keeps exactly today's behaviour.
     */
    private fun resolvePaperSize(
        current: PaperSize,
        reported: List<PaperSize>,
        printer: PrinterDevice?
    ): PaperSize {
        val printerDefault = printer
            ?.let { reportedMediaDefault(it.capabilitiesJson).media }
            ?.let { paperSizeFromReportedToken(it) }
        return resolvePaperSizeChoice(current, reported, printerDefault).size
    }

    private fun <T> chooseOption(current: T, options: List<T>, fallback: T): T {
        return when {
            current in options -> current
            options.isNotEmpty() -> options.first()
            else -> fallback
        }
    }

    private fun chooseMedia(current: String, options: List<String>): String {
        return when {
            current in options -> current
            options.isNotEmpty() -> options.first()
            else -> "Auto"
        }
    }

    private fun preferredProtocol(printer: PrinterDevice?): PrinterProtocol {
        if (printer == null) return PrinterProtocol.AUTO
        val supported = supportedProtocols(printer)
        val saved = safeProtocol(settings.lastProtocol)
        return when {
            saved in supported -> saved
            printer.resolveAutoProtocol() in supported -> printer.resolveAutoProtocol()
            else -> supported.firstOrNull() ?: PrinterProtocol.AUTO
        }
    }
}
