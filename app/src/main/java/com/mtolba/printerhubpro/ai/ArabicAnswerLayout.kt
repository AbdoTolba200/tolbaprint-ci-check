package com.mtolba.printerhubpro.ai

/**
 * How a Latin or numeric literal sits inside an Arabic answer.
 *
 * Rendering isolates such a run from the Arabic around it, but isolation cannot repair a
 * sentence whose meaning depends on where the run was put: a raw JSON fragment, a path or a long
 * identifier dropped into the middle of an Arabic sentence still reads wrong once it is isolated.
 * This is the model-side half of the same problem, kept in one place so the cloud chat prompt and
 * the on-device chat prompt say the same thing.
 *
 * It reduces how often the renderer has to save a badly built line. It does not replace the
 * renderer, and nothing downstream may assume the model obeyed it.
 */
internal object ArabicAnswerLayout {

    /** One sentence per line, in the order the model reads them. */
    val lines: List<String> = listOf(
        "When you answer in Arabic, do not place raw JSON, code, file paths or long Latin identifiers inside an Arabic sentence.",
        "Put them on their own line, or refer to them in words and put them after the sentence.",
        "The same for a model name that contains digits."
    )
}
