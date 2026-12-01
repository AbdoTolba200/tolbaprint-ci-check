package com.mtolba.printerhubpro.brain.ui

import android.content.Context
import com.mtolba.printerhubpro.brain.BrainFacts
import com.mtolba.printerhubpro.brain.BrainHandles
import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainWiring
import com.mtolba.printerhubpro.brain.DocFacts
import com.mtolba.printerhubpro.brain.DocKind
import com.mtolba.printerhubpro.brain.FaultCode
import com.mtolba.printerhubpro.brain.FileFormat
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import com.mtolba.printerhubpro.brain.memory.BrainMemoryFactory
import com.mtolba.printerhubpro.brain.memory.LearningStore
import com.mtolba.printerhubpro.brain.memory.MemoryKind
import com.mtolba.printerhubpro.brain.printFlowGate
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterOnlineState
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
        val atMs: Long
    )

    private val pending = ConcurrentHashMap<String, Pending>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ------------------------------------------------------------------ suggestions

    override suspend fun suggestSettings(printerId: String): SuggestionView? = suggest(printerId, null)

    /**
     * What the UI may tell us about the document. Bridge args (all optional): fileFormat (lowercase extension such as
     * "pdf" or "jpg", or a mime subtype), pageCount (int, only when > 0), kind ("image" or "document"). Anything
     * missing or unreadable falls back to "unknown document, 1 page", which is what the first version did.
     * kind "image" is read as a PHOTO hint (rules: color, high quality); "document" adds no hint.
     */
    class DocHint(val fileFormat: String? = null, val pageCount: Int? = null, val kind: String? = null) {
        companion object {
            /** Reads the three optional bridge args. Wrong types are ignored. */
            fun fromArgs(args: Map<*, *>): DocHint = DocHint(
                fileFormat = args["fileFormat"] as? String,
                pageCount = (args["pageCount"] as? Number)?.toInt(),
                kind = args["kind"] as? String
            )
        }
    }

    /** [hint] comes from the bridge arguments (T5's optional suggestSettings args). Null behaves as before. */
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
            // The port only gets a printer id, so the document is unknown here and the draft is the plain default.
            val request = BrainRequest.SuggestSettings(
                printer = facts,
                doc = docFacts(hint),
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
            pending[printerId] = Pending(request, result, System.currentTimeMillis())
            SuggestionView(
                values = mapOf(
                    "paperSize" to s.paperSize.name,
                    "colorMode" to s.colorMode.name,
                    "duplexMode" to s.duplexMode.name,
                    "quality" to s.quality.name
                ),
                reason = reason
            )
        }
    }

    override suspend fun explainFault(printerId: String): FaultView? {
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return null
        refreshSettings()
        val code = faultOf(printer) ?: return null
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

    private fun docFacts(h: DocHint?): DocFacts {
        if (h == null) return DocFacts(FileFormat.OTHER, pageCount = 1, fileCount = 1)
        val format = formatOf(h.fileFormat)
        val kind = if (h.kind?.trim()?.lowercase() == "image") DocKind.PHOTO else null
        val pages = h.pageCount?.takeIf { it in 1..9999 } ?: 1
        return DocFacts(format, pageCount = pages, fileCount = 1, kindHint = kind)
    }

    private fun formatOf(raw: String?): FileFormat {
        val f = raw?.trim()?.lowercase()?.take(120) ?: return FileFormat.OTHER
        return when {
            f == "pdf" -> FileFormat.PDF
            f in IMAGE_EXT || f.startsWith("image/") -> FileFormat.IMAGE
            f == "doc" || f == "docx" || f.contains("wordprocessingml") || f == "msword" -> FileFormat.DOCX
            f == "xls" || f == "xlsx" || f.contains("spreadsheetml") || f == "vnd.ms-excel" -> FileFormat.XLSX
            f == "ppt" || f == "pptx" || f.contains("presentationml") || f == "vnd.ms-powerpoint" -> FileFormat.PPTX
            f == "txt" || f == "plain" || f == "text/plain" -> FileFormat.TEXT
            else -> FileFormat.OTHER
        }
    }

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
    fun onPrintSucceeded(printerId: String, payload: PrintPayload) {
        scope.launch {
            try {
                store.recordSuccessfulPrint(
                    printerId = printerId,
                    fileKind = DocKind.OTHER.name,
                    paper = payload.paperSize.name,
                    color = payload.colorMode.name,
                    duplex = payload.duplexMode.name,
                    quality = payload.quality.name,
                    paperSource = payload.paperSource.name,
                    copies = payload.copies,
                    submitSucceeded = true
                )
                val p = pending.remove(printerId) ?: return@launch
                if (System.currentTimeMillis() - p.atMs > PENDING_TTL_MS) return@launch
                val s = p.result.suggestion
                val unedited = s.paperSize == payload.paperSize && s.colorMode == payload.colorMode &&
                    s.duplexMode == payload.duplexMode && s.quality == payload.quality
                if (unedited) handles.router.onAccepted(p.request, p.result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Learning is best effort and must never reach the print result.
            }
        }
    }

    // ------------------------------------------------------------------ saved suggestions

    override suspend fun listSaved(): SavedListView {
        val items = ArrayList<SavedItemView?>()
        for (r in store.listExamples(PAGE, 0)) {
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
        private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "bmp", "gif")
        private const val PENDING_TTL_MS = 15 * 60 * 1000L
        private val ID_OK = Regex("^[A-Za-z0-9_.:-]{1,128}$")
        private val CHOICE_KEYS = setOf("paper", "color", "duplex", "quality", "fault", "kind")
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
                val lm = BrainWiring.localModel(app)
                val handles = BrainWiring.create(
                    app, repo, { snap.aiEnabled }, { snap.aiProviderId },
                    local = lm.provider, localReady = { lm.ready() }, localText = lm.text
                )
                val adapter = BrainUiAdapter(repo, handles, BrainMemoryFactory.get(app).store, snap)
                BrainUiBridge.port = adapter
                installed = adapter
                adapter
            }
        }

        /** Hook for the bridge's submit path. No-op until [install] ran. */
        fun notifyPrintSucceeded(printerId: String, payload: PrintPayload) {
            installed?.onPrintSucceeded(printerId, payload)
        }
    }
}
