package com.mtolba.printerhubpro.brain

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat route. The point of these tests is what the surface is told: a missing on-device model
 * is the only case where the app may say the phone cannot answer. A model that exists and produces
 * nothing must leave the turn empty, because saying "this phone cannot answer" then would be false.
 */
class BrainRouterChatTest {

    private class FixedChat(
        private val answer: ChatAnswer?,
        private val delayMs: Long = 0L,
        private val throwIt: Boolean = false
    ) : LocalChatProvider {
        override suspend fun answer(request: ChatRequest): ChatAnswer? {
            if (delayMs > 0L) delay(delayMs)
            if (throwIt) throw IllegalStateException("model fell over")
            return answer
        }
    }

    private fun router(chat: LocalChatProvider?, ready: Boolean = true): BrainRouter = BrainRouter(
        rules = object : DecisionProvider {
            override val source: BrainSource = BrainSource.RULES
            override suspend fun decide(request: BrainRequest, examples: List<MemoryExample>): BrainResult? = null
        },
        local = null,
        cloud = null,
        gate = SuggestionGate { _, result -> result },
        consent = object : ConsentStore {
            override fun isCloudAllowed(): Boolean = false
            override fun consentVersion(): Int = 0
        },
        memory = object : MemoryStore {
            override suspend fun examples(request: BrainRequest, limit: Int): List<MemoryExample> = emptyList()
            override suspend fun recordAccepted(request: BrainRequest, result: BrainResult) = Unit
        },
        env = object : RouterEnv {
            override fun nowMs(): Long = 0L
            override fun networkAvailable(): Boolean = false
            override fun localModelReady(): Boolean = ready
        },
        localChat = chat
    )

    private fun question(text: String = "ليه الطابعة واقفة؟") = ChatRequest(LocalText.request(text))

    @Test
    fun noModelOnThePhoneSaysSo() = runBlocking {
        val turn = router(chat = null).routeChat(question())
        assertNull(turn.answer)
        assertEquals(ChatReply.Reason.LOCAL_NOT_READY, turn.reason)
        // And that reason is the only one that becomes the cannot-answer line.
        assertEquals(ChatReply.KEY_LOCAL_ONLY, ChatReply.cannotKey(turn.reason?.code))
    }

    @Test
    fun aModelThatIsNotLoadedIsTheSameAnswer() = runBlocking {
        val turn = router(chat = FixedChat(ChatAnswer("جاهز.")), ready = false).routeChat(question())
        assertEquals(ChatReply.Reason.LOCAL_NOT_READY, turn.reason)
    }

    @Test
    fun anAnswerComesBackWithNoReason() = runBlocking {
        val turn = router(chat = FixedChat(ChatAnswer("الطابعة جاهزة، والورق موجود."))).routeChat(question())
        assertEquals("الطابعة جاهزة، والورق موجود.", turn.answer?.text)
        assertNull(turn.reason)
    }

    @Test
    fun aModelThatProducesNothingSaysNothing() = runBlocking {
        val turn = router(chat = FixedChat(null)).routeChat(question())
        assertNull(turn.answer)
        assertNull(turn.reason)
        // Nothing is shown, and nothing false is claimed about the phone.
        assertNull(ChatReply.cannotKey(turn.reason?.code))
    }

    @Test
    fun aModelThatFallsOverSaysNothing() = runBlocking {
        val turn = router(chat = FixedChat(ChatAnswer("x"), throwIt = true)).routeChat(question())
        assertNull(turn.answer)
        assertNull(turn.reason)
    }

    @Test
    fun aHangingModelDoesNotHoldTheTurn() = runBlocking {
        val started = System.currentTimeMillis()
        val turn = router(chat = FixedChat(ChatAnswer("x"), delayMs = 2_000L)).routeChat(question(), timeoutMs = 80L)
        val elapsed = System.currentTimeMillis() - started
        assertNull(turn.answer)
        assertNull(turn.reason)
        assertTrue("routeChat waited $elapsed ms for an 80 ms budget", elapsed < 1_000L)
    }

    @Test
    fun anEmptyQuestionAsksNothingAndSaysNothing() = runBlocking {
        val turn = router(chat = FixedChat(ChatAnswer("x"))).routeChat(question("   "))
        assertNull(turn.answer)
        assertNull(turn.reason)
    }
}
