package com.mtolba.printerhubpro.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The assistant answers in the language the user wrote in.
 *
 * The line used to read "Answer the user's latest message clearly in Arabic" with no condition, so
 * an English question was answered in Arabic. Arabic is now the fallback for a message whose
 * language is not clear, and nothing else. This is a deliberate change to a prompt line, not a
 * rendering fix: it decides what language the model writes in, before any text reaches the screen.
 */
class AiPromptBuilderChatLanguageTest {

    private fun prompt(userMessage: String = "why is my printer jammed") = AiPromptBuilder().chat(
        AiChatRequest(
            printer = null,
            status = null,
            diagnostics = null,
            recentJobs = emptyList(),
            history = emptyList(),
            userMessage = userMessage
        )
    )

    @Test
    fun answersInTheLanguageTheUserWroteIn() {
        assertTrue(
            prompt().contains("Answer the user's latest message in the language they wrote in.")
        )
    }

    @Test
    fun arabicIsOnlyTheFallbackForAnUnclearMessage() {
        val built = prompt()
        assertTrue(built.contains("If the message is ambiguous or mixed, answer in Arabic."))
        assertFalse(built.contains("clearly in Arabic"))
        // Count only the language lines. The literal-placement rule (ArabicAnswerLayout) names
        // Arabic twice on purpose, so a count over the whole prompt would be counting two rules
        // and would go red as soon as both rules are in the same prompt.
        val languageLines = built.lines().filter {
            it.startsWith("Answer the user's latest message") ||
                it.startsWith("If the message is ambiguous or mixed")
        }
        assertEquals("expected the two language lines", 2, languageLines.size)
        assertEquals(1, Regex("Arabic").findAll(languageLines.joinToString("\n")).count())
    }

    @Test
    fun theLanguageLineIsReadAfterTheSnapshotItAppliesTo() {
        val built = prompt()
        val snapshot = built.indexOf("Conversation snapshot:")
        val language = built.indexOf("Answer the user's latest message in the language they wrote in.")
        assertTrue("snapshot line missing", snapshot >= 0)
        assertTrue("language line must follow the snapshot", language > snapshot)
    }
}
