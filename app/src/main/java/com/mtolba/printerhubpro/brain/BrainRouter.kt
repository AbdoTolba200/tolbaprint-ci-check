package com.mtolba.printerhubpro.brain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Rules (always on), then the on-device model, then the cloud model, each tried only when the
 * previous answer is not confident enough. Every answer passes the gate. Any failure, timeout,
 * abstention or rejected answer is silent: the caller gets the best gated answer so far, and in
 * the worst case the rules answer or an explicit "no change" result. route() does not throw
 * (except for the caller's own cancellation).
 *
 * The cloud is used only when a provider is installed, consent is stored, the network is up and
 * the task is eligible. Cloud answers are remembered only through [onAccepted], after the gate
 * and after the user accepted them.
 */
/**
 * The two thresholds that decide how far a route goes. Order stays rules, then on-device model, then cloud.
 * To make the cloud ask even after a confident on-device answer (cloud as a second opinion), set
 * [LOCAL_SUFFICIENT] above 1f. Until the user chooses, a local answer at or above 0.7 ends the route.
 */
object RouterDefaults {
    const val RULES_SUFFICIENT = 0.8f
    const val LOCAL_SUFFICIENT = 0.7f
}

class BrainRouter(
    private val rules: DecisionProvider,
    private val local: DecisionProvider?,
    private val cloud: DecisionProvider?,
    private val gate: SuggestionGate,
    private val consent: ConsentStore,
    private val memory: MemoryStore,
    private val env: RouterEnv,
    private val budgets: Budgets = Budgets(),
    private val sufficientConfidence: Float = RouterDefaults.RULES_SUFFICIENT,
    private val cloudEligible: Set<TaskType> = setOf(
        TaskType.SUGGEST_SETTINGS,
        TaskType.EXPLAIN_FAULT,
        TaskType.CLASSIFY_DOCUMENT
    ),
    /** Memory examples are for the on-device model. Send them to the cloud only if the consent screen says so. */
    private val examplesToCloud: Boolean = false,
    /** On-device reader for [LocalTextRequest]. There is deliberately no cloud counterpart. */
    private val localText: LocalTextProvider? = null,
    /** On-device chat. Like [localText], there is deliberately no cloud counterpart on this path. */
    private val localChat: LocalChatProvider? = null,
    /** An on-device answer at or above this ends the route, so the cloud is not asked after it. */
    private val localSufficientConfidence: Float = RouterDefaults.LOCAL_SUFFICIENT
) {
    /** [callGate] overrides the constructor gate for this call (the print flow passes one built from the live printer state). */
    suspend fun route(request: BrainRequest, callGate: SuggestionGate = gate): BrainResult {
        val start = env.nowMs()
        val rulesOut = rulesAnswer(request, callGate)
        var best = rulesOut.result
        // The rules answered and the gated suggestion is the request's own current settings: nothing to
        // change, so no model and no cloud. A rules throw or a gate rejection is not this: it falls through.
        if (rulesOut.settled) return best
        if (best.meta.confidence >= sufficientConfidence) return best

        fun remaining(): Long = budgets.totalMs - (env.nowMs() - start)

        if (local != null && runCatchingFlag { env.localModelReady() }) {
            val r = attempt(local, request, callGate, minOf(budgets.localMs, remaining()), withExamples = true)
            if (r != null && r.meta.confidence > best.meta.confidence) best = r
            if (best.meta.confidence >= sufficientConfidence) return best
            if (best.meta.source == BrainSource.LOCAL_MODEL && best.meta.confidence >= localSufficientConfidence) return best
        }

        val cloudOk = cloud != null &&
            request.task in cloudEligible &&
            runCatchingFlag { consent.isCloudAllowed() } &&
            runCatchingFlag { env.networkAvailable() }
        if (cloudOk) {
            val r = attempt(cloud!!, request, callGate, minOf(budgets.cloudMs, remaining()), withExamples = examplesToCloud)
            if (r != null && r.meta.confidence > best.meta.confidence) best = r
        }
        return best
    }

    /**
     * Understands a short typed request on-device. Rules first; then the local text model when it
     * is installed and ready. The cloud is never involved: [LocalTextRequest] is not a
     * [BrainRequest], and this path has no cloud parameter. No example from memory is passed
     * and nothing is remembered, so the text is not stored anywhere. The answer goes through the
     * same gate as any settings suggestion.
     *
     * The only text entry on the router, and it never reads an ask as "no change": an ask comes back as
     * [BrainResult.Ask], so the caller has to decide what to do with the question. A second entry used to
     * cast an ask to Settings, which dropped the question without saying so; it is deleted rather than
     * left as a trap for the next caller, and BrainRouterTest pins that no text entry returning Settings
     * can come back.
     *
     * An on-device ask ends the route and outranks a weaker rules change, so a chosen setting is not
     * overwritten without the user being asked. It skips [SuggestionGate] (nothing to apply); instead it
     * must be on-device and carry the request's own current settings as its baseline.
     * Rules with confidence at or above [sufficientConfidence] still return before the model is read.
     *
     * Precedence between the pre-model routing rule and this ask path: for the question family the rule
     * wins outright and the ask path is never entered. The question check below runs before the rules
     * reader and before any model read, so a model that would also ask for the same text cannot produce
     * a second question - not because the confidence bar happens to hold, but because the model is never
     * consulted. "Wins" therefore means the ask path is not reached, never that both run and one result
     * is discarded. RoutingPrecedenceTest pins both sides: zero model calls for a question, and the same
     * provider still asked for a command so the zero is real.
     */
    suspend fun routeTextOrAsk(request: LocalTextRequest, callGate: SuggestionGate = gate): BrainResult {
        val structured = request.structuredRequest()
        val noChange = BrainResult.Settings(request.current, BrainMeta(0f, BrainSource.RULES, ReasonKey.NO_CHANGE))
        if (request.text.isBlank) return noChange
        // Pre-model routing rule (PrintRequestRouter), question family only. A question is answered by the rule
        // itself, at a confidence that ends the route: the model is never read, so a model that would also ask
        // cannot produce a second question, by rule and not because the confidence bar happens to hold. The
        // answer is "no change"; it is never an Ask and never a proposal.
        val family = PrintRequestRouter.classify(request)
        if (family == RequestFamily.QUESTION) {
            return BrainResult.Settings(request.current, BrainMeta(sufficientConfidence, BrainSource.RULES, ReasonKey.NO_CHANGE))
        }
        val start = env.nowMs()
        var best: BrainResult.Settings = try {
            val r = RulesTextInterpreter.interpret(request)
            (callGate.validate(structured, r) as? BrainResult.Settings) ?: noChange
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            noChange
        } catch (e: Exception) {
            noChange
        }
        if (best.meta.confidence >= sufficientConfidence) return best
        val model = localText ?: return best
        if (!runCatchingFlag { env.localModelReady() }) return best
        val timeoutMs = minOf(budgets.localMs, budgets.totalMs - (env.nowMs() - start))
        if (timeoutMs <= 0L) return best
        val answer = try {
            withTimeoutOrNull(timeoutMs) { model.interpretOrAsk(request) }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            null
        } ?: return best
        if (answer is BrainResult.Ask) {
            // Family 3: every setting the text names is already the current one, so there is nothing to propose
            // and an ask that arrived on this row is dropped here rather than passed to the UI as an overwrite
            // prompt. The model was still read; it is the answer that is refused, not the call, so the drop cannot
            // be mistaken for the model being unavailable. PrintRequestRouter.sanitizeAsk states the same rule and
            // would also drop an ask on family 4; family 4 is exempt on purpose (see the KDoc on RequestFamily): a
            // vague or chatty request still gets the model's clarifying question, which RoutingPrecedenceTest pins
            // with theSameProviderIsAskedForACommandSoTheZeroIsReal. Family 1 never reaches this point.
            val askable = family != RequestFamily.COMMAND_NO_CHANGE
            return if (askable && answer.meta.source == BrainSource.LOCAL_MODEL && answer.current == request.current) answer else best
        }
        if (answer.meta.source != BrainSource.LOCAL_MODEL) return best
        val gated = try {
            callGate.validate(structured, answer) as? BrainResult.Settings
        } catch (e: Exception) {
            null
        } ?: return best
        // Copies come only from the user's typed request, never from the model's guess.
        val typedCopies = RulesTextInterpreter.interpret(request).suggestion.copies
        val guarded = gated.copy(suggestion = gated.suggestion.copy(copies = typedCopies))
        // A gate that refused something says so on the result, and that verdict outranks a higher-scoring rule
        // reading: a rule that read nothing must not hide the printer refusing what the model did read.
        if (guarded.meta.confidence > best.meta.confidence ||
            (guarded.refused.isNotEmpty() && best.refused.isEmpty())
        ) best = guarded
        return best
    }

    /**
     * Answers one chat turn on the device.
     *
     * There is deliberately no cloud parameter here: a [ChatRequest] is not a [BrainRequest], and
     * nothing on this path can reach a provider. The cloud side of the assistant is a later loop in
     * which the on-device model asks it as a tool; until that exists, this is the only chat path.
     *
     * The answer is treated as untrusted text. It is capped by [ChatAnswer] and nothing here assumes
     * it is well formed, in the right language, or that it followed any prompt rule: the renderer is
     * what makes a badly formatted answer readable, and it runs whatever this returns.
     *
     * A missing model is the one case the app can describe truthfully ([ChatReply.Reason.LOCAL_NOT_READY]).
     * A model that exists and produces nothing, throws, or runs out of time leaves the turn empty, so
     * the surface says nothing rather than claiming the phone cannot answer.
     */
    suspend fun routeChat(request: ChatRequest, timeoutMs: Long = budgets.localMs): ChatTurn {
        if (request.question.isBlank) return ChatTurn(null, null)
        val model = localChat ?: return ChatTurn(null, ChatReply.Reason.LOCAL_NOT_READY)
        if (!runCatchingFlag { env.localModelReady() }) return ChatTurn(null, ChatReply.Reason.LOCAL_NOT_READY)
        if (timeoutMs <= 0L) return ChatTurn(null, null)
        val answer = try {
            withTimeoutOrNull(timeoutMs) { model.answer(request) }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            null
        }
        return if (answer == null) ChatTurn(null, null) else ChatTurn(answer, null)
    }

    /** Call when the user accepts a suggestion. Only a gated cloud answer is stored. */
    suspend fun onAccepted(request: BrainRequest, result: BrainResult, callGate: SuggestionGate = gate) {
        if (result.meta.source != BrainSource.CLOUD) return
        val checked = try {
            callGate.validate(request, result)
        } catch (e: Exception) {
            null
        } ?: return
        try {
            memory.recordAccepted(request, checked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Memory is best effort. The accepted suggestion is already applied.
        }
    }

    /** [settled] is true only when the rules answered and the gated settings suggestion equals the request's current. */
    private class RulesOutcome(val result: BrainResult, val settled: Boolean)

    private suspend fun rulesAnswer(request: BrainRequest, callGate: SuggestionGate): RulesOutcome {
        val answered = try {
            rules.decide(request)?.takeIf { it.meta.source == BrainSource.RULES && it.task == request.task }
                ?.let { callGate.validate(request, it) }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            null
        }
        if (answered == null) return RulesOutcome(fallback(request), settled = false)
        val settled = request is BrainRequest.SuggestSettings && answered is BrainResult.Settings &&
            answered.suggestion == request.current
        return RulesOutcome(answered, settled)
    }

    private suspend fun attempt(
        provider: DecisionProvider,
        request: BrainRequest,
        callGate: SuggestionGate,
        timeoutMs: Long,
        withExamples: Boolean
    ): BrainResult? {
        if (timeoutMs <= 0L) return null
        val answer = try {
            withTimeoutOrNull(timeoutMs) {
                val examples = if (!withExamples) emptyList() else try {
                    memory.examples(request, MAX_EXAMPLES).take(MAX_EXAMPLES)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
                provider.decide(request, examples)
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            null
        } ?: return null
        // A provider may not claim another source or answer another task.
        if (answer.meta.source != provider.source || answer.task != request.task) return null
        // The structured job is not trained to ask and has nothing chosen to protect (its baseline is the
        // default draft). An Ask here is dropped: it is never applied and never reaches the gate.
        if (answer is BrainResult.Ask) return null
        return try {
            callGate.validate(request, answer)
        } catch (e: Exception) {
            null
        }
    }

    private fun runCatchingFlag(block: () -> Boolean): Boolean = try {
        block()
    } catch (e: Exception) {
        false
    }

    private fun fallback(request: BrainRequest): BrainResult {
        val meta = BrainMeta(0f, BrainSource.RULES, ReasonKey.NO_CHANGE)
        return when (request) {
            is BrainRequest.SuggestSettings -> BrainResult.Settings(request.current, meta)
            is BrainRequest.ExplainFault -> BrainResult.Fault(request.fault, listOf(ActionKey.RETRY_LATER), meta)
            is BrainRequest.ClassifyDocument -> BrainResult.Classification(DocKind.OTHER, meta)
            is BrainRequest.NameScan -> BrainResult.ScanName("Scan_%04d-%02d-%02d_%03d".format(
                java.util.Locale.ROOT,
                request.year.coerceIn(2000, 2999),
                request.month.coerceIn(1, 12),
                request.day.coerceIn(1, 31),
                request.sequence.coerceIn(0, 999)
            ), meta)
        }
    }

    private companion object {
        const val MAX_EXAMPLES = 4
    }
}
