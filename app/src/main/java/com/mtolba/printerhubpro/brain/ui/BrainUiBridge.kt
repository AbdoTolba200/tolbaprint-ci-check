package com.mtolba.printerhubpro.brain.ui

import com.mtolba.printerhubpro.brain.AmbiguousDuplex
import com.mtolba.printerhubpro.brain.DiagnosticsReading
import com.mtolba.printerhubpro.brain.LocalText
import com.mtolba.printerhubpro.brain.UnsupportedFinishing
import com.mtolba.printerhubpro.faults.text.FaultDbPort
import com.mtolba.printerhubpro.faults.flow.FaultNextFixPort
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Flutter-facing side of the suggestion layer (Team 5 seam).
 *
 * The brain package (Team 1) implements [BrainUiPort] in one adapter and
 * installs it with [BrainUiBridge.port]. Until then, or if the adapter fails,
 * every method answers `ok=false` and the UI shows nothing: rules-only
 * behaviour, nothing blocks.
 *
 * Rules kept here, on purpose, so they can be tested without Android:
 *  - arguments are validated (ids are short and plain), never passed through;
 *  - suggestions have a short time budget and never throw;
 *  - responses carry only whitelisted keys; values are plain strings;
 *  - nothing is logged: no arguments, no payloads (audit log stays clean);
 *  - a proposal is data only. Nothing here can submit a print.
 *
 * Cloud consent methods (getCloudConsentStatus, grantCloudConsent,
 * revokeCloudConsent) belong to Team 4 and are NOT handled here.
 */
object BrainUiBridge {
    const val METHOD_SUGGEST_SETTINGS = "suggestSettings"
    const val METHOD_EXPLAIN_FAULT = "explainFault"
    const val METHOD_EXPLAIN_JOB_FAILURE = "explainJobFailure"
    const val METHOD_FAULT_NEXT_FIX = "faultNextFix"
    const val METHOD_INTERPRET_REQUEST = "interpretRequest"
    const val METHOD_LIST_SAVED = "listSavedSuggestions"
    const val METHOD_DELETE_SAVED = "deleteSavedSuggestion"
    const val METHOD_RESET_SAVED = "resetSavedSuggestions"
    const val METHOD_EXPLAIN_OPTIONS = "explainOptions"
    const val METHOD_EXPLAIN_STATUS = "explainStatus"
    const val METHOD_EXPLAIN_DIAGNOSTICS = "explainDiagnostics"

    val METHODS: Set<String> = setOf(
        METHOD_SUGGEST_SETTINGS,
        METHOD_EXPLAIN_FAULT,
        METHOD_EXPLAIN_JOB_FAILURE,
        METHOD_FAULT_NEXT_FIX,
        METHOD_INTERPRET_REQUEST,
        METHOD_LIST_SAVED,
        METHOD_DELETE_SAVED,
        METHOD_RESET_SAVED,
        METHOD_EXPLAIN_OPTIONS,
        METHOD_EXPLAIN_STATUS,
        METHOD_EXPLAIN_DIAGNOSTICS,
    )

    /** Keys a settings suggestion may carry. Anything else is dropped. */
    val SUGGESTION_KEYS: Set<String> = setOf("paperSize", "colorMode", "duplexMode", "quality")

    /**
     * Keys a typed-request reading may carry: the suggestion keys, plus paper source (a tray can be
     * named) and copies (the user's own typed request is the only thing allowed to change it).
     */
    val TEXT_KEYS: Set<String> = setOf("paperSize", "colorMode", "duplexMode", "quality", "paperSource", "copies")

    /** Document kinds a reply may name. Any other value is left out. */
    val DOC_KIND_NAMES: Set<String> = setOf("photo", "document", "spreadsheet", "slides", "form", "receipt", "id_card", "other")

    const val SUGGEST_BUDGET_MS = 2_500L

    /** The typed request: the rules answer at once, the on-device model gets the router's own budget. */
    const val TEXT_BUDGET_MS = 3_500L
    const val LIST_BUDGET_MS = 5_000L
    const val MAX_ITEMS = 500
    const val MAX_LABEL_CHARS = 120

    @Volatile
    var port: BrainUiPort? = null

    /**
     * The vendor error-code database, when the app has installed it. Absent or failing, every method
     * answers exactly as it does today.
     */
    @Volatile
    var faultDb: FaultDbPort? = null

    /** What to offer after "that did not work". Null means the panel shows no next fix. */
    var faultNext: FaultNextFixPort? = null

    private val ID_REGEX = Regex("^[A-Za-z0-9_.:-]{1,128}$")

    suspend fun handle(method: String, args: Map<*, *>): Map<String, Any?> {
        val p = port ?: return fail("UNAVAILABLE")
        return try {
            when (method) {
                METHOD_SUGGEST_SETTINGS -> suggest(p, args)
                METHOD_EXPLAIN_FAULT -> explain(p, args)
                METHOD_EXPLAIN_JOB_FAILURE -> explainJob(p, args)
                METHOD_FAULT_NEXT_FIX -> nextFix(args)
                METHOD_INTERPRET_REQUEST -> interpret(p, args)
                METHOD_LIST_SAVED -> list(p)
                METHOD_DELETE_SAVED -> delete(p, args)
                METHOD_RESET_SAVED -> reset(p)
                METHOD_EXPLAIN_OPTIONS -> options(p, args)
                METHOD_EXPLAIN_STATUS -> status(p, args)
                METHOD_EXPLAIN_DIAGNOSTICS -> diagnostics(p, args)
                else -> fail("UNKNOWN_METHOD")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Never leak a message: it could carry user data.
            fail("FAILED")
        }
    }

    private suspend fun suggest(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val id = plainId(args["printerId"]) ?: return fail("BAD_ARGUMENT")
        val view = withTimeoutOrNull(SUGGEST_BUDGET_MS) { p.suggestSettings(id, fileFormatOf(args["fileFormat"]), pageCountOf(args["pageCount"]), kindOf(args["kind"])) }
            ?: return fail("NONE")
        val values = view.values
            .filterKeys { it in SUGGESTION_KEYS }
            .filterValues { it.isNotBlank() && it.length <= 64 }
        if (values.isEmpty()) return fail("NONE")
        val reply = LinkedHashMap<String, Any?>()
        reply["ok"] = true
        reply["values"] = values
        reply["reason"] = reasonOf(view.reason)
        docKindOf(view.docKind)?.let { reply["docKind"] = it }
        return reply
    }

    private suspend fun explain(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val id = plainId(args["printerId"]) ?: return fail("BAD_ARGUMENT")
        val db = faultDb?.faultDetail(id) ?: emptyMap()
        val view = withTimeoutOrNull(SUGGEST_BUDGET_MS) { p.explainFault(id) }
            ?: return fail("NONE")
        val reply = LinkedHashMap<String, Any?>(faultReply(view))
        reply.putAll(db)
        return reply
    }

    /** Why a failed job failed, from that job's own words. Same reply shape as explainFault. */
    /**
     * What to offer after the user says a fix did not work. The port decides everything, including
     * whether the web is asked at all; the bridge only parses the argument and hands it over.
     */
    private suspend fun nextFix(args: Map<*, *>): Map<String, Any?> {
        val port = faultNext ?: return emptyMap()
        val jobId = plainId(args["jobId"])
        val printerId = plainId(args["printerId"]) ?: ""
        // Fix keys are table refs with '|' and spaces; plainId would drop them. See FaultNextFix.parseTried.
        val tried = com.mtolba.printerhubpro.faults.flow.FaultNextFix.parseTried(args["tried"])
        if (jobId == null && printerId.isEmpty()) return emptyMap()
        return port.nextFix(jobId, printerId, tried)
    }

    private suspend fun explainJob(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val id = plainId(args["jobId"]) ?: return fail("BAD_ARGUMENT")
        val db = faultDb?.jobFailureDetail(id) ?: emptyMap()
        val view = withTimeoutOrNull(SUGGEST_BUDGET_MS) { p.explainJobFailure(id) }
            ?: return fail("NONE")
        val reply = LinkedHashMap<String, Any?>(faultReply(view))
        reply.putAll(db)
        return reply
    }

    /**
     * The user's typed print request. Local only: the text goes to the on-device reader and nowhere
     * else. It is never logged, stored or echoed, and the reply carries enum names only.
     */
    private suspend fun interpret(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val id = plainId(args["printerId"]) ?: return fail("BAD_ARGUMENT")
        val text = textOf(args["text"]) ?: return fail("BAD_ARGUMENT")
        // Stapling, punching and binding cannot be requested from this app: refuse the whole request
        // out loud, before any reader sees it, instead of dropping the word or faking success.
        UnsupportedFinishing.detect(text)?.let {
            return mapOf(
                "ok" to false,
                "refusals" to listOf(mapOf("key" to it.key, "code" to "NOT_SUPPORTED"))
            )
        }
        // Duplex with no edge named: nobody may guess the edge (the rules never infer it and the
        // model's schema has no "unspecified"), so the request pauses here and the UI asks. Nothing
        // is applied. An edge word anywhere, or a negated mention, goes through to the readers.
        if (AmbiguousDuplex.detect(text)) {
            return mapOf("ok" to false, "clarify" to "duplexMode")
        }
        val view = withTimeoutOrNull(TEXT_BUDGET_MS) {
            p.interpretRequest(
                id,
                text,
                draftOf(args["current"]),
                fileFormatOf(args["fileFormat"]),
                pageCountOf(args["pageCount"]),
                kindOf(args["kind"])
            )
        } ?: return fail("NONE")
        val values = view.values
            .filterKeys { it in TEXT_KEYS }
            .filterValues { it.isNotBlank() && it.length <= 32 }
        val ask = view.overwriteAsk
        // An ask with no proposed values is still an answer: it is the question, and dropping it here
        // would leave the user's chosen setting silently overwritten by nothing at all.
        // A reply to a question (PrinterAnswer) is an answer too: values are empty and there is no ask, but the
        // user asked something and must be told. Blank counts as no answer.
        val answer = view.answer?.takeIf { it.isNotBlank() }
        // A setting the print flow refused travels as a refusal, not as a value: the screen keeps what it had
        // and says, per setting, that this printer cannot do it that way. Without this the reading reached the
        // screen as "nothing to say" and the person was told their words could not be matched to a setting.
        val refusals = view.refused
            .filterKeys { it in TEXT_KEYS }
            .filterValues { it.isNotBlank() && it.length <= 32 }
            .map { (key, requested) ->
                mapOf(
                    "key" to key,
                    "requested" to requested,
                    "code" to view.refusalCode.ifBlank { "NOT_SUPPORTED" }
                )
            }
        if (values.isEmpty() && ask == null && answer == null && refusals.isEmpty()) return fail("NONE")
        val reply = mapOf(
            "ok" to true,
            "values" to values,
            "reason" to (if (view.reason == "request") "request" else "printer"),
            // Shape read by SuggestionVm: true for a plain ask, or {ask: true, keys: [...]} when it
            // names what it would overwrite. false (absent) keeps the old behaviour exactly.
            "overwriteAsk" to when {
                ask == null -> false
                ask.isEmpty() -> true
                else -> mapOf("ask" to true, "keys" to ask)
            }
        ) + (if (answer != null) mapOf("answer" to answer) else emptyMap())
        // A refusal is not ok when nothing else came with it: the screen keeps its values and shows the
        // per-setting line. When a reading carried some values and refused others, the carried values are
        // still applied, so the reply stays ok and the refusals travel beside them.
        return when {
            refusals.isEmpty() -> reply
            values.isEmpty() -> reply + mapOf("ok" to false, "refusals" to refusals)
            else -> reply + mapOf("refusals" to refusals)
        }
    }

    /**
     * What the print options mean on this printer and what the app does with each value. Read-only:
     * the answer is a description, and nothing here can change a setting or submit a print.
     */
    private suspend fun options(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val id = plainId(args["printerId"]) ?: return fail("BAD_ARGUMENT")
        val view = withTimeoutOrNull(SUGGEST_BUDGET_MS) { p.explainOptions(id) } ?: return fail("NONE")
        val families = view.families.mapNotNull { family ->
            if (family.key !in OPTION_FAMILY_KEYS) return@mapNotNull null
            val entries = family.entries.take(MAX_OPTION_VALUES).mapNotNull { entry ->
                if (!KEY_REGEX.matches(entry.value)) return@mapNotNull null
                if (entry.state !in OPTION_STATES) return@mapNotNull null
                mapOf(
                    "value" to entry.value,
                    "state" to entry.state,
                    "sentAs" to (entry.sentAs.takeIf { KEY_REGEX.matches(it) } ?: entry.value),
                )
            }
            if (entries.isEmpty()) return@mapNotNull null
            mapOf("key" to family.key, "entries" to entries)
        }
        if (families.isEmpty()) return fail("NONE")
        return mapOf(
            "ok" to true,
            "families" to families,
            "finishing" to view.finishing.filter { it in FINISHING_KEYS },
        )
    }

    /**
     * The printer's own state in plain words. Read-only, and the answer is only the states the app
     * already parsed: nothing here can change a setting or submit a print.
     *
     * All four readings are required. A status missing one would read as "the printer did not say",
     * when the truth would be that the app failed to ask, so a partial answer shows nothing.
     */
    private suspend fun status(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val id = plainId(args["printerId"]) ?: return fail("BAD_ARGUMENT")
        val view = withTimeoutOrNull(SUGGEST_BUDGET_MS) { p.explainStatus(id) } ?: return fail("NONE")
        if (view.headline !in STATUS_HEADLINES) return fail("NONE")
        val byKey = mutableMapOf<String, String>()
        for (line in view.lines) {
            val allowed = STATUS_LINE_STATES[line.key] ?: continue
            if (line.state !in allowed) return fail("NONE")
            // A repeated reading would say one thing twice and hide another.
            if (byKey.put(line.key, line.state) != null) return fail("NONE")
        }
        if (byKey.size != STATUS_LINE_KEYS.size) return fail("NONE")
        return mapOf(
            "ok" to true,
            "headline" to view.headline,
            "lines" to STATUS_LINE_KEYS.map { mapOf("key" to it, "state" to byKey.getValue(it)) },
        )
    }

    /**
     * What a diagnostics run means. The app sends only what it already decided about each check:
     * its status, the cause it assigned, and whether the check was live or from the last discovery.
     * A check's name and its failure text are free text and are not accepted here at all, so nothing
     * a printer or a network said can come back as an instruction or leave as a description.
     *
     * The reading itself is [DiagnosticsReading], a pure function: no model, no network, no port.
     */
    private fun diagnostics(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val raw = args["tests"] as? List<*> ?: return fail("BAD_ARGUMENT")
        if (raw.isEmpty()) return fail("NONE")
        if (raw.size > MAX_DIAGNOSTIC_CHECKS) return fail("BAD_ARGUMENT")
        val findings = raw.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val status = DIAGNOSTIC_STATUSES[map["status"]?.toString() ?: ""] ?: return@mapNotNull null
            val fault = DIAGNOSTIC_FAULTS[map["fault"]?.toString() ?: ""] ?: return@mapNotNull null
            val source = DIAGNOSTIC_SOURCES[map["source"]?.toString() ?: ""] ?: return@mapNotNull null
            DiagnosticsReading.Finding(status, fault, source)
        }
        // A check the app could not classify is dropped, not guessed at; if none survive, nothing.
        if (findings.isEmpty()) return fail("NONE")
        val reading = DiagnosticsReading.read(findings)
        return mapOf(
            "ok" to true,
            "headline" to reading.headline,
            "causes" to reading.causes.map { mapOf("fault" to it.fault, "count" to it.count) },
            "total" to reading.total,
            "failed" to reading.failed,
            "warned" to reading.warned,
            "unknown" to reading.unknown,
            "stale" to reading.stale,
        )
    }

    private fun faultReply(view: FaultView): Map<String, Any?> {
        if (!KEY_REGEX.matches(view.faultKey)) return fail("NONE")
        val actions = view.actionKeys.filter { KEY_REGEX.matches(it) }.take(5)
        return mapOf("ok" to true, "faultKey" to view.faultKey, "actionKeys" to actions)
    }

    private suspend fun list(p: BrainUiPort): Map<String, Any?> {
        val view = withTimeoutOrNull(LIST_BUDGET_MS) { p.listSaved() } ?: return fail("FAILED")
        val items = view.items.take(MAX_ITEMS).map {
            mapOf(
                "id" to it.id,
                "kind" to (if (it.kind in KINDS) it.kind else "choice"),
                "label" to it.label.take(MAX_LABEL_CHARS),
                "createdAtMs" to it.createdAtMs,
            )
        }
        return mapOf("ok" to true, "items" to items, "totalBytes" to view.totalBytes)
    }

    private suspend fun delete(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val id = plainId(args["id"]) ?: return fail("BAD_ARGUMENT")
        val done = withTimeoutOrNull(LIST_BUDGET_MS) { p.deleteSaved(id) } ?: false
        return if (done) mapOf("ok" to true) else fail("FAILED")
    }

    private suspend fun reset(p: BrainUiPort): Map<String, Any?> {
        val done = withTimeoutOrNull(LIST_BUDGET_MS) { p.resetSaved() } ?: false
        return if (done) mapOf("ok" to true) else fail("FAILED")
    }

    private val KEY_REGEX = Regex("^[A-Z][A-Z0-9_]{0,47}$")

    /** Option families and value states an options guide may carry. Anything else is dropped. */
    val OPTION_FAMILY_KEYS: Set<String> = setOf("paperSize", "paperSource", "colorMode", "duplexMode", "quality")
    val OPTION_STATES: Set<String> = setOf("unchanged", "changed", "notListed", "notReported", "notChecked")

    /** Finishing the app cannot ask any printer for: the payload has no field for it. */
    val FINISHING_KEYS: Set<String> = setOf("staple", "punch", "bind")

    /** The one thing worth saying first. Keys only; the wording lives in the app. */
    val STATUS_HEADLINES: Set<String> = setOf(
        "offline", "paperJammed", "paperEmpty", "tonerEmpty", "error",
        "paperLow", "tonerLow", "warning", "degraded",
        "ready", "partlyReported", "unknown",
    )

    /** The four readings a status always carries, in the order the app shows them. */
    val STATUS_LINE_KEYS: List<String> = listOf("online", "paper", "toner", "error")

    /**
     * Per reading, the states the model enums define. A state outside its own reading is refused,
     * so a paper state can never arrive as the answer for toner.
     */
    val STATUS_LINE_STATES: Map<String, Set<String>> = mapOf(
        "online" to setOf("ONLINE", "OFFLINE", "BUSY", "DEGRADED", "UNKNOWN", "NOT_REPORTED", "UNSUPPORTED"),
        "paper" to setOf("READY", "LOW", "EMPTY", "JAMMED", "UNKNOWN", "NOT_REPORTED", "UNSUPPORTED"),
        "toner" to setOf("OK", "LOW", "EMPTY", "UNKNOWN", "NOT_REPORTED", "UNSUPPORTED"),
        "error" to setOf("NONE", "WARNING", "ERROR", "UNKNOWN", "NOT_REPORTED", "UNSUPPORTED"),
    )

    /** Per check, the three codes the app may send. Anything else is dropped, never guessed. */
    val DIAGNOSTIC_STATUSES: Map<String, DiagnosticsReading.Status> = mapOf(
        "healthy" to DiagnosticsReading.Status.HEALTHY,
        "warning" to DiagnosticsReading.Status.WARNING,
        "critical" to DiagnosticsReading.Status.CRITICAL,
        "unknown" to DiagnosticsReading.Status.UNKNOWN,
    )
    val DIAGNOSTIC_FAULTS: Map<String, DiagnosticsReading.Fault> =
        DiagnosticsReading.Fault.values().associateBy { it.code }
    val DIAGNOSTIC_SOURCES: Map<String, DiagnosticsReading.Source> = mapOf(
        "live" to DiagnosticsReading.Source.LIVE,
        "stored" to DiagnosticsReading.Source.STORED,
    )

    const val MAX_DIAGNOSTIC_CHECKS = 200
    const val MAX_OPTION_VALUES = 12
    private val KINDS = setOf("choice", "term", "habit")

    private fun reasonOf(raw: String): String = if (raw == "printer") "printer" else "history"

    private val FORMAT_REGEX = Regex("^[a-z0-9]{1,10}$")
    private val DOC_KINDS = setOf("image", "document")

    private fun fileFormatOf(raw: Any?): String? =
        (raw as? String)?.trim()?.lowercase()?.takeIf { FORMAT_REGEX.matches(it) }

    private fun pageCountOf(raw: Any?): Int? =
        (raw as? Number)?.toInt()?.takeIf { it in 1..100000 }

    private fun kindOf(raw: Any?): String? =
        (raw as? String)?.trim()?.lowercase()?.takeIf { it in DOC_KINDS }

    private fun plainId(raw: Any?): String? {
        val s = (raw as? String)?.trim() ?: return null
        return if (ID_REGEX.matches(s)) s else null
    }

    /** The typed request itself. Capped at the on-device reader's own limit; longer is refused, never cut. */
    private fun textOf(raw: Any?): String? {
        val s = (raw as? String)?.trim() ?: return null
        return s.takeIf { it.isNotEmpty() && it.length <= LocalText.MAX_REQUEST_CHARS }
    }

    /** The print setup draft, limited to the keys this path may read. Anything else is ignored. */
    private fun draftOf(raw: Any?): Map<String, String> {
        val map = raw as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((key, value) in map) {
            val name = key as? String ?: continue
            if (name !in TEXT_KEYS) continue
            val text = when (value) {
                is String -> value.trim().takeIf { it.isNotEmpty() && it.length <= 32 }
                is Number -> value.toInt().takeIf { it in 1..99 }?.toString()
                else -> null
            } ?: continue
            out[name] = text
        }
        return out
    }

    private fun docKindOf(raw: String?): String? =
        raw?.trim()?.lowercase()?.takeIf { it in DOC_KIND_NAMES }

    private fun fail(code: String): Map<String, Any?> = mapOf("ok" to false, "error" to code)
}

/** Implemented once by the brain package (adapter). All calls may suspend. */
interface BrainUiPort {
    /** Document hints are optional; null means the app did not know. */
    suspend fun suggestSettings(
        printerId: String,
        fileFormat: String?,
        pageCount: Int?,
        kind: String?,
    ): SuggestionView?
    suspend fun explainFault(printerId: String): FaultView?

    /** Why a failed job failed, from that job's own message. Null when nothing is recognizable. */
    suspend fun explainJobFailure(jobId: String): FaultView? = null

    /**
     * Reads the user's typed print request on the device. [text] is never logged, stored or sent
     * anywhere; [current] is the print setup draft (keys in TextRequestReader.KEYS). Null means the
     * request named nothing the draft does not already have.
     */
    suspend fun interpretRequest(
        printerId: String,
        text: String,
        current: Map<String, String>,
        fileFormat: String?,
        pageCount: Int?,
        kind: String?,
    ): TextInterpretationView? = null

    /**
     * The print options this printer offers and what the app does with each value. Null means the
     * printer is unknown to the app; the UI then shows nothing.
     */
    suspend fun explainOptions(printerId: String): OptionsGuideView? = null

    /**
     * The printer's own state in plain words. Null means the printer is unknown to the app; the UI
     * then shows nothing.
     */
    suspend fun explainStatus(printerId: String): StatusSummaryView? = null

    suspend fun listSaved(): SavedListView
    suspend fun deleteSaved(id: String): Boolean
    suspend fun resetSaved(): Boolean
}

data class SuggestionView(val values: Map<String, String>, val reason: String, val docKind: String? = null)

/** Only enum names and the fields that changed. The request text never comes back. */
data class TextInterpretationView(
    val values: Map<String, String>,
    val reason: String,
    /**
     * Non-null when the on-device model wants to ask before overwriting a setting the user already
     * chose. The list names the keys it would change (empty when it kept every setting as it was).
     * [values] carries the proposed values so the sheet can say what would change; nothing is applied.
     */
    val overwriteAsk: List<String>? = null,
    /**
     * Non-null when the typed text was a question. A rule-authored reply built from the printer's own
     * states (PrinterAnswer): no model, no number, nothing applied. [values] is empty then.
     */
    val answer: String? = null,
    /**
     * The settings the reading named that the print flow would not carry, with the value that was asked
     * for, and [refusalCode] naming why. Empty when nothing was refused. Nothing in here is applied: the
     * screen keeps its own value and says, per setting, that the printer cannot do it that way.
     */
    val refused: Map<String, String> = emptyMap(),
    val refusalCode: String = ""
)

data class FaultView(val faultKey: String, val actionKeys: List<String>)

/** One print option family, its values in the app's own order. Keys and enum names only, no free text. */
data class OptionsGuideView(val families: List<OptionsFamilyView>, val finishing: List<String>)

data class OptionsFamilyView(val key: String, val entries: List<OptionsEntryView>)

/** [state] is one of BrainUiBridge.OPTION_STATES; [sentAs] is what the app would send instead. */
data class OptionsEntryView(val value: String, val state: String, val sentAs: String)

/** The one thing worth saying first, and the four readings behind it. Keys and enum names only. */
data class StatusSummaryView(val headline: String, val lines: List<StatusLineView>)

/** [key] is one of BrainUiBridge.STATUS_LINE_KEYS; [state] is a name from that reading's model enum. */
data class StatusLineView(val key: String, val state: String)

data class SavedItemView(val id: String, val kind: String, val label: String, val createdAtMs: Long)

data class SavedListView(val items: List<SavedItemView>, val totalBytes: Long)
