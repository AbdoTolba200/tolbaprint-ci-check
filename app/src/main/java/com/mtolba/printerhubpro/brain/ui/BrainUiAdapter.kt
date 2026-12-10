package com.mtolba.printerhubpro.brain.ui

import android.content.Context
import com.mtolba.printerhubpro.brain.BrainFacts
import com.mtolba.printerhubpro.brain.DefaultPaperSizeSource
import com.mtolba.printerhubpro.brain.BrainHandles
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainWiring
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.FaultCode
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.FileKindReader
import com.mtolba.printerhubpro.brain.JobFaultMapper
import com.mtolba.printerhubpro.brain.PrintOptionsGuide
import com.mtolba.printerhubpro.brain.PrinterAnswer
import com.mtolba.printerhubpro.brain.PrintRequestRouter
import com.mtolba.printerhubpro.brain.PrinterStatusSummary
import com.mtolba.printerhubpro.brain.QuestionShape
import com.mtolba.printerhubpro.brain.PrinterFacts
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.RequestFamily
import com.mtolba.printerhubpro.brain.RulesProvider
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.brain.StructuralGate
import com.mtolba.printerhubpro.brain.SuggestionGate
import com.mtolba.printerhubpro.brain.TextRequestReader
import com.mtolba.printerhubpro.brain.memory.BrainMemoryFactory
import com.mtolba.printerhubpro.core.identity.IdentityReadFromDiagnostics
import com.mtolba.printerhubpro.brain.memory.LearningStore
import com.mtolba.printerhubpro.brain.memory.MemoryKind
import com.mtolba.printerhubpro.brain.memory.PhraseLearning
import com.mtolba.printerhubpro.brain.printFlowGate
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.errorState
import com.mtolba.printerhubpro.model.onlineState
import com.mtolba.printerhubpro.model.paperState
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.model.safeProtocol
import com.mtolba.printerhubpro.model.tonerState
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.resolveCapabilityState
import com.mtolba.printerhubpro.repo.PrinterRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Kotlin side of the suggestion UI: implements [BrainUiPort] over the router (T1), the memory store
 * (T3) and the live printer repository, and installs itself into [BrainUiBridge].
 *
 * Nothing here submits a print. A suggestion is data for draft fields only. The printer, protocol,
 * page range and copies are never part of a suggestion.
 *
 * Reason mapping to the UI: FROM_RECENT_PRINTS -> "history"; DOC_TYPE_DEFAULT, PRINTER_LIMITS,
 * FROM_REQUEST -> "printer"; NO_CHANGE and RULE -> no suggestion (the UI shows nothing).
 *
 * Saved suggestions (memory store -> T5 list items). Item id = "<tag>:<value>" so a delete knows the kind:
 *   e:<exampleId>   MemoryKind.EXAMPLE  -> kind "choice"  label "A4 · COLOR · SIMPLEX · NORMAL" (enum names, no free text)
 *   g:<glossaryId>  MemoryKind.GLOSSARY -> kind "term"    label "<term> = <canonical>" (the user's own words)
 *   p:<hex>         MemoryKind.PREF     -> kind "habit"   label "<printer name> · paper: A4" (no printer id; the name is left out if the printer is gone); hex = UTF-8 of "scope|key"
 *   h:<historyId>   MemoryKind.HISTORY  -> kind "habit"   label "A4 · MONO · SIMPLEX · NORMAL"
 * Items whose id would not pass the bridge id check (A-Z a-z 0-9 _ . : -, up to 128) are left out of the list.
 * The audit log and the cache are not listed. "Delete all" calls LearningStore.reset(), which clears everything
 * including the audit rows.
 */
class BrainUiAdapter private constructor(
    private val repo: PrinterRepository,
    private val handles: BrainHandles,
    private val store: LearningStore,
    private val phrases: PhraseLearning,
    private val settingsSource: SettingsSnapshot
) : BrainUiPort {

    /** Latest AppSettings values the router lambdas read. Updated before every router call. */
    class SettingsSnapshot {
        @Volatile var aiEnabled: Boolean = false
        @Volatile var aiProviderId: String = ""
    }

    private data class Pending(
        val request: BrainRequest.SuggestSettings,
        val result: BrainResult.Settings,
        val atMs: Long,
        /** The gate this answer passed. onAccepted must re-validate with the same gate, not the router default. */
        val gate: SuggestionGate
    )

    private val pending = ConcurrentHashMap<String, Pending>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ------------------------------------------------------------------ suggestions

    override suspend fun suggestSettings(
        printerId: String,
        fileFormat: String?,
        pageCount: Int?,
        kind: String?
    ): SuggestionView? =
        suggest(printerId, if (fileFormat == null && pageCount == null && kind == null) null else DocHint(fileFormat, pageCount, kind))

    /**
     * What the UI may tell us about the document (already sanitized by the bridge): fileFormat (lowercase extension
     * such as "pdf" or "jpg"), pageCount (int, only when > 0), kind ("image" or "document"). Anything
     * missing or unreadable falls back to "unknown document, 1 page", which is what the first version did.
     * kind "image" is read as a PHOTO hint (rules: color, high quality); "document" adds no hint.
     */
    class DocHint(val fileFormat: String? = null, val pageCount: Int? = null, val kind: String? = null)

    /** [hint] is null when the app sent no document hints. That behaves like the first version. */
    suspend fun suggest(printerId: String, hint: DocHint?): SuggestionView? {
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return null
        refreshSettings()
        val capability = resolveCapabilityState(
            printer = printer,
            protocol = printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)),
            hasPdfPageSelection = false
        )
        val gate = printFlowGate(capability.support, PrintExecutionPath.DIRECT_BACKEND)
        val facts = BrainFacts.printer(printer)
        return withContext(Dispatchers.Default) {
            val past = try {
                handles.history.recent(printerId, 60)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            // The document kind is the app's hint, else the brain's own classification (rules, then the
            // on-device model; the cloud is never asked). The draft is the plain default.
            val doc = docFacts(hint)
            val classified = doc.copy(kindHint = classifyKind(doc, gate))
            val request = BrainRequest.SuggestSettings(
                printer = facts,
                doc = classified,
                history = past,
                current = DEFAULT_DRAFT
            )
            val result = handles.router.route(request, gate) as? BrainResult.Settings ?: return@withContext null
            val reason = when (result.meta.reason) {
                ReasonKey.FROM_RECENT_PRINTS -> "history"
                ReasonKey.DOC_TYPE_DEFAULT, ReasonKey.PRINTER_LIMITS, ReasonKey.FROM_REQUEST -> "printer"
                ReasonKey.NO_CHANGE, ReasonKey.RULE -> return@withContext null
            }
            if (result.meta.confidence <= 0f) return@withContext null
            val s = result.suggestion
            pending[printerId] = Pending(request, result, System.currentTimeMillis(), gate)
            SuggestionView(
                values = mapOf(
                    "paperSize" to s.paperSize.name,
                    "colorMode" to s.colorMode.name,
                    "duplexMode" to s.duplexMode.name,
                    "quality" to s.quality.name
                ),
                reason = reason,
                docKind = kindKey(classified.kindHint)
            )
        }
    }

    override suspend fun explainFault(printerId: String): FaultView? {
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return null
        refreshSettings()
        val code = faultOf(printer) ?: return null
        return faultView(printer, code)
    }

    /**
     * Why a job failed, from that job's own message and log rather than only from what the printer
     * reports now. The printer's live state is the fallback when the message names nothing
     * recognizable. A job that did not fail, or one whose words mean nothing, answers nothing.
     */
    override suspend fun explainJobFailure(jobId: String): FaultView? {
        val job = try {
            repo.jobs.first().firstOrNull { it.id == jobId }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        if (!isFailed(job)) return null
        refreshSettings()
        val fromJob = JobFaultMapper.of(listOf(job.message, job.diagnosticLog))
        val printer = job.printerId?.let { id -> repo.printers.first().firstOrNull { it.id == id } }
        // The printer record is gone: answer from the rules only, with no printer facts to send anywhere.
        if (printer == null) return fromJob?.let { rulesFaultView(it) }
        val code = fromJob ?: faultOf(printer) ?: return null
        return faultView(printer, code)
    }

    private fun isFailed(job: com.mtolba.printerhubpro.model.PrintJob): Boolean =
        job.status.equals(JobStatus.FAILED.name, ignoreCase = true) ||
            job.lifecycleState.equals(JobStatus.FAILED.name, ignoreCase = true)

    private suspend fun faultView(printer: PrinterDevice, code: FaultCode): FaultView? {
        val capability = resolveCapabilityState(
            printer = printer,
            protocol = printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)),
            hasPdfPageSelection = false
        )
        val gate = printFlowGate(capability.support, PrintExecutionPath.DIRECT_BACKEND)
        val result = withContext(Dispatchers.Default) {
            handles.router.route(BrainRequest.ExplainFault(code, BrainFacts.printer(printer)), gate)
        } as? BrainResult.Fault ?: return null
        if (result.meta.confidence <= 0f || result.fault == FaultCode.UNKNOWN) return null
        // Keys are the brain's own enum names (FaultCode, ActionKey). The UI maps them to text.
        return FaultView(result.fault.name, result.actions.map { it.name })
    }

    /** Rules-only answer for a fault whose printer no longer exists. Never reaches the network. */
    private suspend fun rulesFaultView(code: FaultCode): FaultView? {
        val request = BrainRequest.ExplainFault(code, goneFacts())
        val answer = try {
            RulesProvider().decide(request, emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } as? BrainResult.Fault ?: return null
        val checked = StructuralGate.validate(request, answer) as? BrainResult.Fault ?: return null
        if (checked.meta.confidence <= 0f || checked.fault == FaultCode.UNKNOWN) return null
        return FaultView(checked.fault.name, checked.actions.map { it.name })
    }

    /** No printer to read: the fault answer needs no capabilities, so nothing is claimed about them. */
    private fun goneFacts() = PrinterFacts(
        id = "",
        supportedPaperSources = "",
        supportedPaperSizes = "",
        supportedColorModes = "",
        supportedDuplexModes = "",
        supportedQualities = "",
        online = PrinterOnlineState.UNKNOWN,
        paperIssue = false,
        lowToner = false,
        recommendedProtocol = PrinterProtocol.AUTO,
        readiness = -1,
        // No printer to read, so it reported no default: absent, not a chosen size.
        defaultPaperSize = "",
        defaultPaperSizeSource = DefaultPaperSizeSource.NOT_REPORTED,
        loadedMedia = emptyList(),
        loadedMediaReported = false
    )

    /**
     * What the print options mean on this printer and what the app does with each value. Pure local
     * work from the printer's own reported strings: no model, no network, nothing to switch off.
     */
    override suspend fun explainOptions(printerId: String): OptionsGuideView? {
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return null
        val facts = BrainFacts.printer(printer)
        val guide = withContext(Dispatchers.Default) { PrintOptionsGuide.explain(facts) }
        return OptionsGuideView(
            families = guide.families.map { family ->
                OptionsFamilyView(
                    key = family.key,
                    entries = family.entries.map { OptionsEntryView(it.value, it.state.key, it.sentAs) }
                )
            },
            finishing = guide.finishing
        )
    }

    /**
     * The printer's own state in plain words. Every line is a state the app already parsed from
     * what the printer reported, and a reading nobody gave stays "not reported" rather than being
     * folded into ready. Local only: no model, no network, and nothing here prints.
     */
    override suspend fun explainStatus(printerId: String): StatusSummaryView? {
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return null
        val summary = withContext(Dispatchers.Default) {
            PrinterStatusSummary.explain(
                PrinterStatusSummary.StatusFacts(
                    online = printer.onlineState(),
                    paper = printer.paperState(),
                    toner = printer.tonerState(),
                    error = printer.errorState()
                )
            )
        }
        return StatusSummaryView(
            headline = summary.headline,
            lines = summary.lines.map { StatusLineView(it.key, it.state) }
        )
    }

    // ------------------------------------------------------------------ typed request

    /**
     * Reads the user's typed print request on the device and answers with the fields it names.
     * Local only: [text] goes into a [com.mtolba.printerhubpro.brain.LocalText] and no further. It is
     * never logged, stored, remembered or sent anywhere, and the answer is only enum names. The
     * reading still passes the print flow's own gate, so a value the printer cannot do is dropped.
     * Nothing here submits a print.
     */
    override suspend fun interpretRequest(
        printerId: String,
        text: String,
        current: Map<String, String>,
        fileFormat: String?,
        pageCount: Int?,
        kind: String?
    ): TextInterpretationView? {
        if (text.isBlank()) return null
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return null
        refreshSettings()
        val capability = resolveCapabilityState(
            printer = printer,
            protocol = printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)),
            hasPdfPageSelection = false
        )
        val gate = printFlowGate(capability.support, PrintExecutionPath.DIRECT_BACKEND)
        val draft = TextRequestReader.draftOf(current, DEFAULT_DRAFT)
        val hint = if (fileFormat == null && pageCount == null && kind == null) null else DocHint(fileFormat, pageCount, kind)
        return withContext(Dispatchers.Default) {
            val request = TextRequestReader.request(BrainFacts.printer(printer), docFacts(hint), draft, text)
            // A question gets a rule-authored reply from the printer's own states: no values, no model, and
            // no learned-phrase overlay either.
            if (PrintRequestRouter.classify(request) == RequestFamily.QUESTION) {
                val reply = when (PrintRequestRouter.questionShape(request)) {
                    // A question that carries a command is answered as that command: the printer
                    // overview and the capability listing answer a different question. The
                    // job-in-hand shape asks for the missing detail. None of these claims a
                    // setting was applied.
                    QuestionShape.COMMAND -> PrinterAnswer.forCommand(request)
                    QuestionShape.JOB -> PrinterAnswer.forJob(text)
                    else -> PrinterAnswer.compose(
                        raw = text,
                        status = PrinterStatusSummary.StatusFacts(
                            online = printer.onlineState(),
                            paper = printer.paperState(),
                            toner = printer.tonerState(),
                            error = printer.errorState()
                        ),
                        guide = PrintOptionsGuide.explain(request.printer),
                        modelReported = printer.modelHint,
                        modelInferred = printer.modelHintInferred,
                        // §51.40: the scan recorded which way the identity read ended; the answer says that rather
                        // than claiming the printer reported no model.
                        identityNotRead = IdentityReadFromDiagnostics.sentences(printer.diagnosticsJson)
                    )
                }
                return@withContext TextInterpretationView(values = emptyMap(), reason = "question", answer = reply)
            }
            val result = try {
                handles.router.routeTextOrAsk(request, gate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withContext null
            }
            // The model wants to ask before overwriting a setting the user already chose. Nothing is
            // applied and the learned-phrase overlay is skipped: there is no reading to fill in, and
            // the question is about the reading the user just made. The proposed values travel with
            // it only so the sheet can say what would change.
            if (result is BrainResult.Ask) {
                val proposed = result.proposed?.let { TextRequestReader.changedValues(draft, it) }.orEmpty()
                return@withContext TextInterpretationView(
                    values = proposed,
                    reason = "request",
                    overwriteAsk = proposed.keys.toList()
                )
            }
            val settings = result as? BrainResult.Settings ?: return@withContext null
            // Learned phrases (local, opt-out, kill switch): fill only fields the reading left alone, each through the same gate.
            val merged = phrases.overlay(printerId, request, settings, gate)
            val changed = TextRequestReader.changedValues(draft, merged.suggestion)
            if (changed.isEmpty()) {
                // Nothing to carry, and the print flow refused a setting the request named: say which one stayed
                // as it was. Answering null here reaches the person as "could not match that to a setting", which
                // is false - the request was understood, and the printer cannot do it that way.
                if (merged.refused.isEmpty()) return@withContext null
                return@withContext TextInterpretationView(
                    values = emptyMap(),
                    reason = "printer",
                    refused = merged.refused,
                    refusalCode = merged.refusalCode
                )
            }
            TextInterpretationView(
                values = changed,
                reason = if (settings.meta.reason == ReasonKey.FROM_REQUEST) "request" else "printer",
                refused = merged.refused,
                refusalCode = merged.refusalCode
            )
        }
    }

    private fun docFacts(h: DocHint?): DocFacts {
        if (h == null) return DocFacts(FileFormat.OTHER, pageCount = 1, fileCount = 1)
        val format = formatOf(h.fileFormat)
        val kind = if (h.kind?.trim()?.lowercase() == "image") DocKind.PHOTO else null
        val pages = h.pageCount?.takeIf { it in 1..9999 } ?: 1
        return DocFacts(format, pageCount = pages, fileCount = 1, kindHint = kind)
    }

    /**
     * What kind of document this is. The app's own hint wins; otherwise the brain classifies it on
     * the device (rules, then the on-device model, never the cloud) inside a short budget, and a
     * timeout or an unrecognized answer keeps the format's own kind.
     */
    private suspend fun classifyKind(facts: DocFacts, gate: SuggestionGate): DocKind {
        facts.kindHint?.let { return it }
        val fromFormat = RulesProvider.kindOf(facts.format)
        val answer = try {
            withTimeoutOrNull(CLASSIFY_BUDGET_MS) {
                handles.router.route(BrainRequest.ClassifyDocument(facts), gate)
            } as? BrainResult.Classification
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return if (answer != null && answer.meta.confidence > 0f && answer.kind != DocKind.OTHER) answer.kind else fromFormat
    }

    /** The lowercase document kind the UI shows. Only these names ever leave the brain. */
    private fun kindKey(kind: DocKind?): String = when (kind) {
        DocKind.PHOTO -> "photo"
        DocKind.TEXT_DOCUMENT, null -> "document"
        DocKind.SPREADSHEET -> "spreadsheet"
        DocKind.SLIDES -> "slides"
        DocKind.FORM -> "form"
        DocKind.RECEIPT -> "receipt"
        DocKind.ID_CARD -> "id_card"
        DocKind.OTHER -> "other"
    }

    private fun formatOf(raw: String?): FileFormat = FileKindReader.formatOfToken(raw)

    private fun faultOf(p: com.mtolba.printerhubpro.model.PrinterDevice): FaultCode? = when {
        p.onlineState() == PrinterOnlineState.OFFLINE -> FaultCode.PRINTER_OFFLINE
        p.paperState() == PaperTelemetryState.JAMMED -> FaultCode.PAPER_JAMMED
        p.paperState() == PaperTelemetryState.EMPTY -> FaultCode.PAPER_EMPTY
        p.tonerState() == ConsumableState.EMPTY -> FaultCode.TONER_EMPTY
        p.tonerState() == ConsumableState.LOW -> FaultCode.TONER_LOW
        p.onlineState() == PrinterOnlineState.DEGRADED -> FaultCode.SLOW_RESPONSE
        else -> null
    }

    // ------------------------------------------------------------------ print outcome hook

    /**
     * Call once after a print was really submitted (the bridge's submit path). Does two things, off the
     * caller's thread, never throwing:
     *  1. records the print in history (what the next suggestion is based on);
     *  2. if the user continued with exactly the suggested paper size, color, duplex and quality for that
     *     printer, calls router.onAccepted. A user edit is learned through the history only. The router
     *     stores only gated CLOUD answers, so a rules or on-device suggestion stores nothing here.
     */
    fun onPrintSucceeded(
        printerId: String,
        payload: PrintPayload,
        fileName: String? = null,
        mimeType: String? = null,
        pageCount: Int? = null
    ) {
        scope.launch {
            try {
                val p = pending.remove(printerId)?.takeIf { System.currentTimeMillis() - it.atMs <= PENDING_TTL_MS }
                // The kind of the file that was really submitted, never the last suggestion's kind.
                val fileKind = submittedKind(fileName, mimeType, pageCount)
                store.recordSuccessfulPrint(
                    printerId = printerId,
                    fileKind = fileKind.name,
                    paper = payload.paperSize.name,
                    color = payload.colorMode.name,
                    duplex = payload.duplexMode.name,
                    quality = payload.quality.name,
                    paperSource = payload.paperSource.name,
                    copies = payload.copies,
                    submitSucceeded = true
                )
                // The user's final, confirmed choice. Learns the typed phrase only if one was read for this printer.
                phrases.onFinalChoice(
                    printerId,
                    SettingsChoice(payload.paperSize, payload.colorMode, payload.duplexMode, payload.quality, payload.paperSource, payload.copies)
                )
                if (p == null) return@launch
                val s = p.result.suggestion
                val unedited = s.paperSize == payload.paperSize && s.colorMode == payload.colorMode &&
                    s.duplexMode == payload.duplexMode && s.quality == payload.quality
                if (unedited) handles.router.onAccepted(p.request, p.result, p.gate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Learning is best effort and must never reach the print result.
            }
        }
    }

    /**
     * The kind of the file that was submitted. The format comes from its name and MIME type; a PDF or
     * an unrecognized file is classified on the device inside a short budget, and a timeout keeps the
     * format's own kind. Only the kind is kept; the file name never is.
     */
    private suspend fun submittedKind(fileName: String?, mimeType: String?, pageCount: Int?): DocKind {
        val format = FileKindReader.formatOf(fileName, mimeType)
        val fromFormat = RulesProvider.kindOf(format)
        if (format != FileFormat.PDF && format != FileFormat.OTHER) return fromFormat
        val facts = DocFacts(format, pageCount?.takeIf { it in 1..9999 } ?: 1, 1)
        val answer = try {
            withTimeoutOrNull(CLASSIFY_BUDGET_MS) {
                handles.router.route(BrainRequest.ClassifyDocument(facts), StructuralGate)
            } as? BrainResult.Classification
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return if (answer != null && answer.meta.confidence > 0f && answer.kind != DocKind.OTHER) answer.kind else fromFormat
    }

    // ------------------------------------------------------------------ saved suggestions

    override suspend fun listSaved(): SavedListView {
        val items = ArrayList<SavedItemView?>()
        for (r in store.listExamples(PAGE, 0)) {
            // A learned typed phrase is not a saved suggestion: the phrases screen lists those
            // (T3's PhraseLearning), and listing them here would show the same thing twice.
            if (r.task == TYPED_PHRASE_TASK) continue
            val label = r.outputJson.split(';').mapNotNull { part ->
                val k = part.substringBefore('=')
                val v = part.substringAfter('=', "")
                if (k in CHOICE_KEYS && v.isNotEmpty()) v else null
            }.joinToString(" · ")
            items += item("e", r.id, "choice", label.ifBlank { r.task }, r.createdAt)
        }
        for (r in store.listGlossary(PAGE, 0)) items += item("g", r.id, "term", "${r.term} = ${r.canonical}", r.updatedAt)
        // The pref scope is a printer id. The user sees the printer's name, never the id.
        val names = try {
            repo.printers.first().associate { it.id to it.customName.ifBlank { it.name } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyMap()
        }
        for (r in store.listPrefs(PAGE, 0)) {
            val printerName = names[r.scope]?.takeIf { it.isNotBlank() }
            val label = (if (printerName != null) "$printerName · " else "") + "${r.prefKey}: ${r.prefValue}"
            items += item("p", hex(r.scope + "|" + r.prefKey), "habit", label, r.updatedAt)
        }
        for (r in store.listHistory(PAGE, 0)) {
            items += item("h", r.id.toString(), "habit", listOf(r.paper, r.color, r.duplex, r.quality).joinToString(" · "), r.ts)
        }
        val bytes = try { store.stats().approxBytes } catch (e: CancellationException) { throw e } catch (e: Exception) { 0L }
        return SavedListView(items.filterNotNull().sortedByDescending { it.createdAtMs }, bytes)
    }

    override suspend fun deleteSaved(id: String): Boolean {
        val tag = id.substringBefore(':', "")
        val value = id.substringAfter(':', "")
        if (value.isEmpty()) return false
        return when (tag) {
            "e" -> store.delete(MemoryKind.EXAMPLE, value)
            "g" -> store.delete(MemoryKind.GLOSSARY, value)
            "p" -> unhex(value)?.let { store.delete(MemoryKind.PREF, it) } ?: false
            "h" -> store.delete(MemoryKind.HISTORY, value)
            else -> false
        }
    }

    override suspend fun resetSaved(): Boolean = try {
        phrases.reset()
        store.reset()
        pending.clear()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun refreshSettings() {
        try {
            val s = repo.settings.first()
            settingsSource.aiEnabled = s.aiEnabled
            settingsSource.aiProviderId = s.aiProviderId
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            settingsSource.aiEnabled = false
        }
    }

    private fun item(tag: String, value: String, kind: String, label: String, ts: Long): SavedItemView? {
        val id = "$tag:$value"
        return if (ID_OK.matches(id)) SavedItemView(id, kind, label, ts) else null
    }

    private fun hex(s: String): String = s.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

    private fun unhex(s: String): String? = try {
        if (s.length % 2 != 0) null
        else String(ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }, Charsets.UTF_8)
    } catch (e: NumberFormatException) {
        null
    }

    companion object {
        private const val PAGE = 200
        private const val CLASSIFY_BUDGET_MS = 400L
        private const val PENDING_TTL_MS = 15 * 60 * 1000L
        private val ID_OK = Regex("^[A-Za-z0-9_.:-]{1,128}$")
        private val CHOICE_KEYS = setOf("paper", "color", "duplex", "quality", "fault", "kind")

        /** The task a learned typed phrase is stored under (T3's PhraseLearning). */
        private const val TYPED_PHRASE_TASK = "TYPED_PHRASE"
        private val DEFAULT_DRAFT = SettingsChoice(
            PaperSize.A4, ColorMode.AUTO, DuplexMode.AUTO, PrintQuality.NORMAL, PaperSource.AUTO
        )

        @Volatile
        private var installed: BrainUiAdapter? = null

        /** Builds the router and installs this adapter into [BrainUiBridge]. Safe to call more than once. */
        fun install(context: Context, repo: PrinterRepository): BrainUiAdapter = synchronized(this) {
            installed ?: run {
                val app = context.applicationContext
                val snap = SettingsSnapshot()
                // No on-device model in this build: the router goes rules, then cloud. The seam
                // (DecisionProvider / LocalTextProvider) stays open for a local source to return.
                val handles = BrainWiring.create(app, repo, { snap.aiEnabled }, { snap.aiProviderId })
                val mem = BrainMemoryFactory.get(app)
                val adapter = BrainUiAdapter(repo, handles, mem.store, mem.phrases, snap)
                BrainUiBridge.port = adapter
                installed = adapter
                adapter
            }
        }

        /** Hook for the bridge's submit path. No-op until [install] ran. */
        fun notifyPrintSucceeded(
            printerId: String,
            payload: PrintPayload,
            fileName: String? = null,
            mimeType: String? = null,
            pageCount: Int? = null
        ) {
            installed?.onPrintSucceeded(printerId, payload, fileName, mimeType, pageCount)
        }
    }
}
