package com.mtolba.printerhubpro.brain.local

import com.mtolba.printerhubpro.ai.ArabicAnswerLayout

/**
 * The on-device chat prompt.
 *
 * This is the durable home of the answer rules: the cloud chat prompt in AiPromptBuilder and this
 * one must say the same thing, so the literal-placement rule is read from [ArabicAnswerLayout]
 * rather than copied. The language lines are the same words the cloud chat prompt uses.
 *
 * The rules reduce how often a badly built line reaches the screen. They are not a guarantee: the
 * model can ignore them, and the renderer still has to make whatever comes back readable. Nothing
 * downstream may assume this prompt was obeyed.
 *
 * The user's question goes in only after [JaisPrompt.sanitizeFreeText], so a question cannot close
 * the user turn or open a system one. There is no training contract to keep here yet: this job has
 * no trained rows, which is why the prompt is composed in code and not fixed in a codec constant.
 */
internal object ChatPrompt {

    /** Whole prompt cap, the same budget the other on-device jobs use. */
    const val MAX_PROMPT_CHARS = 5000

    /** A chat question may be longer than a print request, but not unbounded. */
    const val MAX_QUESTION_CHARS = 600

    private const val SCOPE =
        "You are the TolbaPrint assistant, running on this phone. " +
            "Answer only about TolbaPrint, printers, printing, scanning and the app's own screens. " +
            "If the app's data does not confirm something, say so instead of guessing. " +
            "Keep the answer short and in plain language."

    /** The fixed system turn, one line per instruction. */
    val SYSTEM: String = buildString {
        appendLine(SCOPE)
        ArabicAnswerLayout.lines.forEach { appendLine(it) }
        appendLine("Answer the user's latest message in the language they wrote in.")
        appendLine("If the message is ambiguous or mixed, answer in Arabic.")
    }.trimEnd()

    /**
     * The full prompt for one question, or null when there is nothing to ask (blank question, or
     * a question that is only control markers) or when the result would not fit the budget.
     */
    fun build(question: String): String? {
        val said = JaisPrompt.sanitizeFreeText(question, MAX_QUESTION_CHARS)
        if (said.isEmpty()) return null
        val prompt = JaisPrompt.build(SYSTEM, said)
        return if (prompt.length > MAX_PROMPT_CHARS) null else prompt
    }
}
