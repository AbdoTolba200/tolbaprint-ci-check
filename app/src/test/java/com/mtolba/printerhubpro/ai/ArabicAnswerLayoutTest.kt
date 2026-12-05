package com.mtolba.printerhubpro.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The renderer isolates a Latin or numeric run inside an Arabic line, but it cannot fix a
 * sentence that put the run in the wrong place. These assertions hold the model-side half of
 * that rule: it names each literal the renderer cannot repair, it moves the literal instead of
 * dropping it, and it stays conditional on the answer being Arabic.
 */
class ArabicAnswerLayoutTest {

    private val rule = ArabicAnswerLayout.lines.joinToString(" ")

    @Test
    fun namesEveryLiteralTheRendererCannotRepair() {
        assertTrue(rule.contains("raw JSON"))
        assertTrue(rule.contains("code"))
        assertTrue(rule.contains("file paths"))
        assertTrue(rule.contains("Latin identifiers"))
        assertTrue(rule.contains("model name"))
        assertTrue(rule.contains("digits"))
    }

    @Test
    fun movesTheLiteralInsteadOfDroppingIt() {
        assertTrue(rule.contains("on their own line"))
        assertTrue(rule.contains("after the sentence"))
        // The fact lives in the literal: a rule that deletes or translates it loses the answer.
        assertFalse(rule.contains("remove"))
        assertFalse(rule.contains("delete"))
        assertFalse(rule.contains("translate"))
    }

    @Test
    fun staysConditionalOnAnArabicAnswer() {
        assertTrue(rule.contains("When you answer in Arabic"))
        // It must not read as "answer in Arabic": the app answers in the user's language.
        assertFalse(rule.contains("Answer in Arabic"))
        assertFalse(rule.contains("always answer in Arabic"))
    }

    @Test
    fun isOneSentencePerLineWithNoEmptyLines() {
        assertTrue(ArabicAnswerLayout.lines.size >= 2)
        ArabicAnswerLayout.lines.forEach { line ->
            assertTrue("empty rule line", line.isNotBlank())
            assertTrue("padded rule line", line == line.trim())
            assertFalse("a rule line carries a newline of its own", line.contains('\n'))
        }
    }
}
