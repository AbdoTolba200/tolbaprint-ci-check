package com.mtolba.printerhubpro.brain

/**
 * One example from the on-device memory, passed to a model as context (2 to 4 per call). Both
 * sides are typed, so an example holds no free text. It still carries the printer id inside the
 * request facts: a cloud serializer must drop PrinterFacts.id and PastPrint.printerId.
 */
data class MemoryExample(val request: BrainRequest, val answer: BrainResult)

/** A source of answers. Returns null to abstain. Must be cancellable; the router enforces timeouts. */
interface DecisionProvider {
    val source: BrainSource
    suspend fun decide(request: BrainRequest, examples: List<MemoryExample> = emptyList()): BrainResult?
}

/** Every answer from every source passes this before it is shown. Null means rejected. */
fun interface SuggestionGate {
    fun validate(request: BrainRequest, result: BrainResult): BrainResult?
}

/**
 * Consent for sending data to a cloud model. Owned by the consent team; read here only.
 *
 * Contract: [isCloudAllowed] is true only if a key is present, consent was given, it has not been
 * revoked, and the stored consent version is at least the current consent version. A stored version
 * below the current one means false until the user consents again. Any read failure means false.
 * It must be cheap and non-blocking: the router calls it on every route.
 */
interface ConsentStore {
    fun isCloudAllowed(): Boolean
    fun consentVersion(): Int
}

/** On-device memory. Owned by the memory team; the router reads examples and records accepted cloud answers. */
interface MemoryStore {
    suspend fun examples(request: BrainRequest, limit: Int = 4): List<MemoryExample>
    suspend fun recordAccepted(request: BrainRequest, result: BrainResult)
}

/** Where recent prints come from. Persistence is not part of this patch. */
interface PrintHistorySource {
    suspend fun recent(printerId: String, limit: Int): List<PastPrint>
}

interface RouterEnv {
    fun nowMs(): Long
    fun networkAvailable(): Boolean
    fun localModelReady(): Boolean
}

data class Budgets(
    val localMs: Long = 2_500L,
    val cloudMs: Long = 3_000L,
    /** Whole route() call, rules included. The eval gate is p95 <= 4 s. */
    val totalMs: Long = 3_800L
)
