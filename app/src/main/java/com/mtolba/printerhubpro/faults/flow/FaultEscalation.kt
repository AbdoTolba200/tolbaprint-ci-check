package com.mtolba.printerhubpro.faults.flow

/**
 * Stage 3: what the app does after the first fix, and what it says when there is nothing left.
 *
 * The flow the user asked for is: give the fix for the fault, and when the user says it did not work, offer the next
 * one; keep going until the local fixes run out, then go to the web; when the web has nothing either, say so plainly.
 * This file is that sequence as a pure function over a state, so it can be tested without a printer, a database or a
 * screen. It has no Android imports and no coroutines on purpose: the same reason
 * [com.mtolba.printerhubpro.repo.PrinterAlertTransitions] is shaped this way, and that file exists because a dropped
 * line at a call site once stayed green through 1534 tests.
 *
 * Two things this file refuses to do, because both are ways of lying to the user:
 *
 *  - It never offers a web fix while a local fix is still untried. [FaultStage.WEB] is reachable only through
 *    [FaultStage.WEB_LOOKUP], and that is reachable only after the last local fix came back "did not work".
 *  - It never lets "nothing left" look like "fixed". [FaultStage.HANDOFF] and [FaultStage.RESOLVED] are different
 *    stages, [FaultEscalationState.isResolved] is false for both the hand-off and every stage before it, and the
 *    words for the hand-off are held in [FaultFixPresentation] where a test checks they never read as a success.
 *
 * The stage names are the strings [com.mtolba.printerhubpro.model.FaultEventEntity.Stage] already persists, so the
 * event row and this state machine cannot drift apart: [FaultStage.entityStage] is the only translation.
 */

/** Where the escalation stands. The order here is the order the flow walks them. */
enum class FaultStage {
    /** The fix of the database record that matched the fault. */
    DB_STEPS,

    /** A further local fix, offered because the previous one did not work. */
    OTHER_CANDIDATES,

    /** The local fixes are used up and the app is asking the web. No fix is on screen in this stage. */
    WEB_LOOKUP,

    /** A fix from a vendor page, visibly unconfirmed. */
    WEB,

    /** Nothing left to try. This is not a success: see [FaultFixPresentation]. */
    HANDOFF,

    /** The user said a fix worked. */
    RESOLVED;

    /** True when the flow has finished, either way. Nothing moves out of a terminal stage. */
    val isTerminal: Boolean get() = this == HANDOFF || this == RESOLVED

    /** True when the user is looking at a fix in this stage. */
    val offersFix: Boolean get() = this == DB_STEPS || this == OTHER_CANDIDATES || this == WEB

    /** The value stored in [com.mtolba.printerhubpro.model.FaultEventEntity.stage]. */
    fun entityStage(): String = when (this) {
        DB_STEPS -> "db_steps"
        OTHER_CANDIDATES -> "other_candidates"
        WEB_LOOKUP, WEB -> "web"
        HANDOFF -> "handoff"
        RESOLVED -> "resolved"
    }
}

/** Why the flow stopped with nothing left to try. Each reason gets its own sentence; none of them says "fixed". */
enum class HandoffReason {
    /** Every local fix and every web fix was offered and none worked. */
    ALL_FIXES_TRIED,

    /** The local fixes ran out and the web lookup found nothing for this fault. */
    WEB_FOUND_NOTHING,

    /** The local fixes ran out and the printer's network was not reachable, so the web lookup could not run. */
    NO_INTERNET
}

/** What the flow remembers between events. Indices are into the lists the caller holds; -1 means "none offered". */
data class FaultEscalationState(
    val stage: FaultStage,
    val localIndex: Int = -1,
    val localCount: Int = 0,
    val webIndex: Int = -1,
    val webCount: Int = 0,
    val handoffReason: HandoffReason? = null
) {
    init {
        require(localCount >= 0 && webCount >= 0) { "counts cannot be negative" }
        require(localIndex < localCount) { "local index $localIndex is past $localCount local fixes" }
        require(webIndex < webCount) { "web index $webIndex is past $webCount web fixes" }
        require((stage == FaultStage.HANDOFF) == (handoffReason != null)) {
            "a hand-off has a reason and no other stage has one"
        }
    }

    /** True only when the user said a fix worked. A hand-off is not resolved, and neither is anything in progress. */
    val isResolved: Boolean get() = stage == FaultStage.RESOLVED

    /** True when there is nothing left to try. The opposite of [isResolved], not a quieter version of it. */
    val isExhausted: Boolean get() = stage == FaultStage.HANDOFF

    /** True while the app should be showing a fix. */
    val isOfferingFix: Boolean get() = stage.offersFix
}

/** What happened. The caller turns the user's answer, the lookup result and the network into one of these. */
sealed interface FaultEscalationEvent {
    /** The user said the fix on screen worked. */
    data object FixWorked : FaultEscalationEvent

    /** The user said the fix on screen did not work. */
    data object FixDidNotWork : FaultEscalationEvent

    /** The web lookup came back. [found] is how many fixes the vendor page yielded; 0 is a real answer. */
    data class WebLookupFinished(val found: Int) : FaultEscalationEvent

    /** The printer could not be reached, so the web lookup could not run. */
    data object NoInternet : FaultEscalationEvent
}

object FaultEscalation {

    /**
     * The state a fault starts in.
     *
     * [localFixCount] is how many fixes the local side has for this fault: 1 for the matched record's own fix, more
     * when the app has further candidates, 0 when nothing matched at all. Zero goes straight to the web, which is the
     * honest start for a fault the database does not know: there is nothing to try locally, so do not pretend there is.
     */
    fun start(localFixCount: Int): FaultEscalationState {
        require(localFixCount >= 0) { "counts cannot be negative" }
        return if (localFixCount > 0) {
            FaultEscalationState(FaultStage.DB_STEPS, localIndex = 0, localCount = localFixCount)
        } else {
            FaultEscalationState(FaultStage.WEB_LOOKUP)
        }
    }

    /**
     * The one transition function. A terminal state ignores every event, and an event that does not belong to the
     * current stage is ignored rather than forced: a web lookup that finishes late must not pull a resolved flow back
     * to the web, and a second "did not work" from a stale screen must not skip a fix.
     */
    fun next(state: FaultEscalationState, event: FaultEscalationEvent): FaultEscalationState {
        if (state.stage.isTerminal) return state
        return when (event) {
            FaultEscalationEvent.FixWorked ->
                if (state.stage.offersFix) state.copy(stage = FaultStage.RESOLVED) else state

            FaultEscalationEvent.FixDidNotWork -> when (state.stage) {
                FaultStage.DB_STEPS, FaultStage.OTHER_CANDIDATES ->
                    if (state.localIndex + 1 < state.localCount) {
                        state.copy(stage = FaultStage.OTHER_CANDIDATES, localIndex = state.localIndex + 1)
                    } else {
                        // The local fixes are used up. The next thing is a lookup, not a fix.
                        state.copy(stage = FaultStage.WEB_LOOKUP, webIndex = -1, webCount = 0)
                    }

                FaultStage.WEB ->
                    if (state.webIndex + 1 < state.webCount) {
                        state.copy(webIndex = state.webIndex + 1)
                    } else {
                        state.copy(stage = FaultStage.HANDOFF, handoffReason = HandoffReason.ALL_FIXES_TRIED)
                    }

                else -> state
            }

            is FaultEscalationEvent.WebLookupFinished -> when {
                state.stage != FaultStage.WEB_LOOKUP -> state
                event.found > 0 -> state.copy(stage = FaultStage.WEB, webIndex = 0, webCount = event.found)
                else -> state.copy(stage = FaultStage.HANDOFF, handoffReason = HandoffReason.WEB_FOUND_NOTHING)
            }

            FaultEscalationEvent.NoInternet ->
                if (state.stage == FaultStage.WEB_LOOKUP) {
                    state.copy(stage = FaultStage.HANDOFF, handoffReason = HandoffReason.NO_INTERNET)
                } else {
                    state
                }
        }
    }

    /**
     * The attempt row the caller appends to the event's `attemptsJson`, in the shape stage 2 already stores:
     * `{"stepRef":"...","source":"vendor_doc|web_unconfirmed","outcome":"worked|did_not_work","at":0}`.
     *
     * It is returned rather than written so this file stays free of JSON and of the DAO. Null when no fix is on
     * screen, because an answer about nothing is not an attempt.
     */
    fun attempt(state: FaultEscalationState, outcome: FaultAttemptOutcome, at: Long): FaultAttempt? {
        if (!state.stage.offersFix) return null
        val web = state.stage == FaultStage.WEB
        val index = if (web) state.webIndex else state.localIndex
        if (index < 0) return null
        return FaultAttempt(
            stepRef = (if (web) "web:" else "local:") + index,
            source = if (web) SOURCE_WEB_UNCONFIRMED else SOURCE_VENDOR_DOC,
            outcome = outcome.wire,
            at = at
        )
    }

    /** The values stage 2 stores in `FaultEventEntity.Source`. Repeated here so this file needs no Room type. */
    const val SOURCE_VENDOR_DOC = "vendor_doc"
    const val SOURCE_WEB_UNCONFIRMED = "web_unconfirmed"
}

/** What the user said about the fix on screen. */
enum class FaultAttemptOutcome(val wire: String) {
    WORKED("worked"),
    DID_NOT_WORK("did_not_work")
}

/** One entry of the event's attempt log. The caller serialises it into `attemptsJson`. */
data class FaultAttempt(
    val stepRef: String,
    val source: String,
    val outcome: String,
    val at: Long
)
