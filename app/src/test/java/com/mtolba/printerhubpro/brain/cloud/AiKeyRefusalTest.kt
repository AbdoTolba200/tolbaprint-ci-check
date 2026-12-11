package com.mtolba.printerhubpro.brain.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C4: the four AI-key refusals reach a person as Arabic sentences, and the message on the exception is that
 * sentence rather than a code or an English reason.
 *
 * The mutation that must turn this red: giving any code no sentence (the `else` branch would answer for it and
 * this would not notice unless the sentence is compared to the fallback), or putting the English reason back
 * into `message`.
 */
class AiKeyRefusalTest {

    @Test
    fun `every code has its own sentence, and none of them is the fallback`() {
        val fallback = AiKeyRefusal.sentence("A_CODE_THIS_BUILD_NEVER_SENDS")
        for (code in AiKeyRefusal.codes) {
            val sentence = AiKeyRefusal.sentence(code)
            assertTrue("$code has no sentence", sentence.isNotBlank())
            assertTrue("$code falls back to the generic sentence", sentence != fallback)
            // Arabic, so the person reads the language the rest of the screen is in.
            assertTrue("$code is not worded in Arabic: $sentence", sentence.any { it in '\u0600'..'\u06FF' })
        }
    }

    @Test
    fun `the exception carries the sentence as its message, not the code`() {
        for (code in AiKeyRefusal.codes) {
            val refusal = AiKeyRefusal(code)
            assertEquals(code, refusal.code)
            assertEquals(AiKeyRefusal.sentence(code), refusal.message)
            assertTrue(refusal is IllegalStateException)
        }
    }

    @Test
    fun `none of the four sentences is the English reason it replaced`() {
        // The words that used to reach a person inside an Arabic frame. A sentence that still contains one of
        // them is the defect, however Arabic the frame around it is.
        val english = listOf("Choose a provider", "Consent is required", "could not be reset", "could not be withdrawn")
        for (code in AiKeyRefusal.codes) {
            val sentence = AiKeyRefusal.sentence(code)
            for (word in english) {
                assertTrue("$code still carries \"$word\": $sentence", !sentence.contains(word))
            }
        }
    }
}
