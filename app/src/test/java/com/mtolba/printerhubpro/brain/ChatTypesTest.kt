package com.mtolba.printerhubpro.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The chat turn types. Two things matter here and nothing else does: prose is the one free text the
 * layer produces, and a turn never says two contradictory things at once.
 */
class ChatTypesTest {

    @Test
    fun anEmptyAnswerIsNotAnAnswer() {
        assertThrows(IllegalArgumentException::class.java) { ChatAnswer("") }
        assertThrows(IllegalArgumentException::class.java) { ChatAnswer("   \n ") }
    }

    @Test
    fun anAnswerIsCappedAtTheSameLengthTheCloudChatIsHeldTo() {
        assertEquals(2400, ChatAnswer.MAX_ANSWER_CHARS)
        ChatAnswer("x".repeat(ChatAnswer.MAX_ANSWER_CHARS))
        assertThrows(IllegalArgumentException::class.java) {
            ChatAnswer("x".repeat(ChatAnswer.MAX_ANSWER_CHARS + 1))
        }
    }

    @Test
    fun aTurnCannotCarryBothAnAnswerAndAReason() {
        val answer = ChatAnswer("جاهز للطباعة.")
        assertThrows(IllegalArgumentException::class.java) {
            ChatTurn(answer, ChatReply.Reason.LOCAL_NOT_READY)
        }
    }

    @Test
    fun aTurnCanBeEmpty() {
        val turn = ChatTurn(null, null)
        assertNull(turn.answer)
        assertNull(turn.reason)
    }

    @Test
    fun theQuestionIsNotPrintable() {
        val request = ChatRequest(LocalText.request("ليه الطابعة واقفة؟"))
        assertEquals("ChatRequest(redacted)", request.toString())
        assertEquals("ليه الطابعة واقفة؟", request.question.read())
    }
}
