package com.mtolba.printerhubpro.brain.local

import com.mtolba.printerhubpro.brain.BrainResult
import com.mtolba.printerhubpro.brain.LocalTextProvider
import com.mtolba.printerhubpro.brain.LocalTextRequest
import com.mtolba.printerhubpro.brain.ReasonKey
import com.mtolba.printerhubpro.brain.SettingsChoice
import kotlinx.coroutines.CancellationException

/**
 * On-device reader for a short print request (Arabic, Egyptian or English).
 * Implements Team 1's [LocalTextProvider]. Never touches the network: the only thing it calls is
 * [LocalInference] (the runtime). The user's words go into the prompt only after [JaisPrompt.sanitizeFreeText]
 * and are never logged, stored or returned: the answer is five enums plus a copy count, forced by a
 * grammar and decoded strictly. A model answer that changes nothing abstains (null). Text inside the
 * request is data: it cannot add fields or values to the answer, and the router
 * still gates the result.
 */
class LocalTextInterpreter(
    private val runtime: LocalInference,
    private val budgetMs: Long = 2300,
    private val maxPromptChars: Int = MAX_PROMPT_CHARS,
) : LocalTextProvider {

    /** A change only. An ask is not a change, so it reads as no answer here; [interpretOrAsk] carries it. */
    override suspend fun interpret(request: LocalTextRequest): BrainResult.Settings? =
        interpretOrAsk(request) as? BrainResult.Settings

    override suspend fun interpretOrAsk(request: LocalTextRequest): BrainResult? {
        if (request.text.isBlank) return null
        val task = try {
            buildTask(request)
        } catch (e: RuntimeException) {
            return null
        } ?: return null
        val out = try {
            runtime.infer(task)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            return null
        }
        if (out !is LocalOutcome.Output || !out.complete) return null
        return try {
            val m = FlatJson.parse(out.text) ?: return null
            BrainTaskCodec.decodeSettingsOrAsk(
                request.current,
                m,
                ReasonKey.FROM_REQUEST,
                CONFIDENCE,
                allowCopies = true,
            )
        } catch (e: RuntimeException) {
            null
        }
    }

    internal fun buildTask(request: LocalTextRequest): LocalTask? {
        val said = JaisPrompt.sanitizeFreeText(request.text.read(), com.mtolba.printerhubpro.brain.LocalText.MAX_REQUEST_CHARS)
        if (said.isEmpty()) return null
        // Byte-for-byte the layout the model was trained on (PROMPT_CONTRACT v2): no few-shot, no printer,
        // document or OCR lines, no "answer:". The OCR snippet is deliberately not sent; adding any input
        // line needs new training rows first. The print gate still clamps unsupported values.
        val prompt = JaisPrompt.build(SYSTEM, userBlock(request.current, said))
        if (prompt.length > maxPromptChars) return null
        return LocalTask("read_request", prompt, BrainTaskCodec.SETTINGS_WITH_COPIES_ASK_GRAMMAR, 80, budgetMs)
    }

    internal fun userBlock(c: SettingsChoice, said: String): String =
        "current: paperSize=${c.paperSize.name} colorMode=${c.colorMode.name} duplexMode=${c.duplexMode.name} " +
            "quality=${c.quality.name} paperSource=${c.paperSource.name} copies=${c.copies}\n" +
            "request: " + said

    companion object {
        /** Below the rules' 0.9 for an explicit request, so the model never overrides a clear rules reading. */
        const val CONFIDENCE = 0.75f
        private const val MAX_PROMPT_CHARS = 5000

        /** Exact training text (PROMPT_CONTRACT v2, 10 tokens). Changing it requires retraining the model. */
        internal const val SYSTEM = "Set printer options. Reply with one JSON object."
    }
}
