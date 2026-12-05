package com.mtolba.printerhubpro.faults.web

/**
 * What the app knows about a fault when it asks the web for a fix. It carries only printer facts, never anything
 * about the user: vendor, model family, and the match key the detector produced (a display message, a printed error
 * code or a light pattern).
 */
data class FaultQuery(
    val vendor: String,
    val modelFamily: String,
    val matchKind: MatchKind,
    val matchValue: String
)

enum class MatchKind { DISPLAY_MESSAGE, PRINTED_ERROR_CODE, LIGHT_PATTERN }

/**
 * The only four outcomes a web lookup can have. [FOUND] is the only one that carries steps. Every other status
 * means "no fix found": the app shows the vendor support hand-off and never fills the gap itself.
 */
enum class WebFixStatus {
    /** The vendor page was read and the fault is in it with at least one step the user can act on. */
    FOUND,

    /** The vendor page was read and the fault is not in it. A real "no fix found". */
    DOC_FOUND_CODE_ABSENT,

    /** The fault is in the page, but every entry is a pointer (for example "see the support code on the computer screen"), so there is no step to show. */
    DOC_FOUND_NO_STEPS,

    /** The page could not be fetched or could not be read as the table this parser expects. */
    DOC_UNREACHABLE,

    /** No parser is registered for this vendor, or no document is known for this model family. */
    VENDOR_UNSUPPORTED
}

/** What a line from a page is: something to do, or something to know. A note is shown as context and never as an action. */
enum class StepKind { INSTRUCTION, NOTE }

/** One step taken from a web page. It can never be mistaken for a vendor error-code database step: it is a different type. */
data class WebFixStep(
    val text: String,
    /** The cause row this step came from, when the page lists several causes under one alert. Null when there is one. */
    val cause: String? = null,
    val sourceUrl: String,
    val sourceSection: String?,
    val fetchedAtMs: Long,
    /**
     * Instruction or note. The default is instruction so that a caller adding a step without thinking about it gets the
     * stricter reading only when the words support it: every step the provider builds goes through [StepClassifier].
     */
    val kind: StepKind = StepKind.INSTRUCTION
)

data class SupportHandoff(val vendor: String, val supportUrl: String?)

/**
 * Result of a web lookup. [confidence] is always [WEB_UNCONFIRMED]. There is deliberately no way to build a result
 * that says "vendor_doc": that value belongs to the vendor error-code database only, and the UI keys the visible
 * "unconfirmed, from the web" badge off this type, not off a string it could forget to check.
 */
data class WebFixResult(
    val status: WebFixStatus,
    val steps: List<WebFixStep>,
    val handoff: SupportHandoff,
    val detail: String? = null
) {
    val confidence: String get() = WEB_UNCONFIRMED

    init {
        require(status == WebFixStatus.FOUND || steps.isEmpty()) { "steps are only allowed when status is FOUND" }
        require(status != WebFixStatus.FOUND || steps.isNotEmpty()) { "FOUND needs at least one step" }
    }

    companion object {
        const val WEB_UNCONFIRMED = "web_unconfirmed"
    }
}

/** Plug point. The first implementation reads vendor documentation pages; a general search can register behind the same interface later. */
interface WebFixProvider {
    suspend fun find(query: FaultQuery): WebFixResult
}
