package com.mtolba.printerhubpro.brain.ui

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
    const val METHOD_LIST_SAVED = "listSavedSuggestions"
    const val METHOD_DELETE_SAVED = "deleteSavedSuggestion"
    const val METHOD_RESET_SAVED = "resetSavedSuggestions"

    val METHODS: Set<String> = setOf(
        METHOD_SUGGEST_SETTINGS,
        METHOD_EXPLAIN_FAULT,
        METHOD_LIST_SAVED,
        METHOD_DELETE_SAVED,
        METHOD_RESET_SAVED,
    )

    /** Keys a settings suggestion may carry. Anything else is dropped. */
    val SUGGESTION_KEYS: Set<String> = setOf("paperSize", "colorMode", "duplexMode", "quality")

    const val SUGGEST_BUDGET_MS = 2_500L
    const val LIST_BUDGET_MS = 5_000L
    const val MAX_ITEMS = 500
    const val MAX_LABEL_CHARS = 120

    @Volatile
    var port: BrainUiPort? = null

    private val ID_REGEX = Regex("^[A-Za-z0-9_.:-]{1,128}$")

    suspend fun handle(method: String, args: Map<*, *>): Map<String, Any?> {
        val p = port ?: return fail("UNAVAILABLE")
        return try {
            when (method) {
                METHOD_SUGGEST_SETTINGS -> suggest(p, args)
                METHOD_EXPLAIN_FAULT -> explain(p, args)
                METHOD_LIST_SAVED -> list(p)
                METHOD_DELETE_SAVED -> delete(p, args)
                METHOD_RESET_SAVED -> reset(p)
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
        return mapOf("ok" to true, "values" to values, "reason" to reasonOf(view.reason))
    }

    private suspend fun explain(p: BrainUiPort, args: Map<*, *>): Map<String, Any?> {
        val id = plainId(args["printerId"]) ?: return fail("BAD_ARGUMENT")
        val view = withTimeoutOrNull(SUGGEST_BUDGET_MS) { p.explainFault(id) }
            ?: return fail("NONE")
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
    suspend fun listSaved(): SavedListView
    suspend fun deleteSaved(id: String): Boolean
    suspend fun resetSaved(): Boolean
}

data class SuggestionView(val values: Map<String, String>, val reason: String)

data class FaultView(val faultKey: String, val actionKeys: List<String>)

data class SavedItemView(val id: String, val kind: String, val label: String, val createdAtMs: Long)

data class SavedListView(val items: List<SavedItemView>, val totalBytes: Long)
