package com.mtolba.printerhubpro.brain.local

import com.mtolba.printerhubpro.brain.BrainRequest
import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.BrainSource
import com.mtolba.printerhubpro.brain.DecisionProvider
import com.mtolba.printerhubpro.brain.MemoryExample

/**
 * Turns a [BrainRequest] into a prompt and grammar and a model answer back into a [BrainResult].
 * [BrainTaskCodec] is the production codec; this class owns only the hand-off to the runtime.
 * Return null from either function to abstain.
 */
interface TaskCodec {
    fun encode(request: BrainRequest, examples: List<MemoryExample>): LocalTask?

    /** Must validate: unknown enum values, wrong shape or low confidence return null. */
    fun decode(request: BrainRequest, text: String): BrainResult?
}

/**
 * [DecisionProvider] for the on-device model. Abstains (null) on every failure path so the router
 * falls back to rules without the user seeing anything. Never throws except coroutine cancellation.
 */
class LocalModelProvider(
    private val runtime: LocalModelRuntime,
    private val codec: TaskCodec,
) : DecisionProvider {
    override val source: BrainSource = BrainSource.LOCAL_MODEL

    override suspend fun decide(request: BrainRequest, examples: List<MemoryExample>): BrainResult? {
        val task = try {
            codec.encode(request, examples)
        } catch (e: RuntimeException) {
            null
        } ?: return null
        return when (val out = runtime.infer(task)) {
            is LocalOutcome.Output -> if (!out.complete) null else try {
                codec.decode(request, out.text)
            } catch (e: RuntimeException) {
                null
            }
            else -> null
        }
    }
}
