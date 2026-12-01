package com.mtolba.printerhubpro.brain.local

class LlmException(message: String) : Exception(message)

enum class StopReason(val code: Int) {
    /** Model emitted an end-of-generation token. */
    EOG(0),
    MAX_TOKENS(1),
    DEADLINE(2),
    CANCELLED(3),
    CONTEXT_FULL(4),
    ERROR(5),

    /** The top-level JSON object closed; generation stopped early. */
    JSON_CLOSED(6);

    companion object {
        fun fromCode(c: Long): StopReason = values().firstOrNull { it.code.toLong() == c } ?: ERROR
    }
}

data class GenerationRequest(
    val prompt: String,
    /** GBNF grammar. Always non-empty in this app. */
    val grammar: String,
    val maxNewTokens: Int,
    val budgetMs: Long,
) {
    override fun toString(): String = "GenerationRequest(redacted)"
}

data class GenerationResult(
    val text: String,
    val promptTokens: Int,
    val newTokens: Int,
    val prefillMs: Long,
    val decodeMs: Long,
    val stop: StopReason,
) {
    override fun toString(): String = "GenerationResult(redacted, stop=$stop, tokens=$newTokens)"
}

/** One loaded model. generate() is blocking and called from one thread at a time. */
interface LlmEngine {
    /** Returns load time in ms. Throws [LlmException] on failure. */
    fun load(modelPath: String, contextSize: Int, threads: Int): Long

    @Throws(LlmException::class)
    fun generate(request: GenerationRequest): GenerationResult

    /** Thread-safe. Makes a running generate() return promptly with [StopReason.CANCELLED]. */
    fun cancel()

    fun close()
}
