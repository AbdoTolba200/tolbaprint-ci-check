package com.mtolba.printerhubpro.brain

/**
 * One chat turn: a typed question in, prose out.
 *
 * The question is free text, so like [LocalTextRequest] this is deliberately not a [BrainRequest]:
 * every type in [BrainRequest] is enums, numbers and ids, so nothing that serialises one can carry
 * a question, and no cloud provider can accept it. The answer is the only free text the decision
 * layer produces, it is produced on the device, and it is capped here rather than at the surface.
 */
class ChatRequest(val question: LocalText) {
    override fun toString(): String = "ChatRequest(redacted)"
}

/**
 * A prose answer, capped at [MAX_ANSWER_CHARS]. Not a [BrainResult]: every [BrainResult] is enums
 * and numbers, and this is text. Nothing else in the layer starts carrying text because this one
 * type does.
 */
data class ChatAnswer(val text: String) {
    init {
        require(text.isNotBlank()) { "an empty answer is not an answer" }
        require(text.length <= MAX_ANSWER_CHARS) { "answer is longer than $MAX_ANSWER_CHARS characters" }
    }

    companion object {
        /** The same cap the cloud chat answer is already held to (AiResponseSanitizer.chat). */
        const val MAX_ANSWER_CHARS = 2400
    }
}

/**
 * What a turn produced: an answer, a reason there is none, or neither.
 *
 * Neither means there is nothing true to say: the question was empty, or a model that exists tried
 * and produced nothing. [ChatReply.Reason] is for the cases where the app can say something true
 * and useful, such as no on-device model being loaded.
 */
data class ChatTurn(val answer: ChatAnswer?, val reason: ChatReply.Reason?) {
    init { require(answer == null || reason == null) { "a turn is an answer or a reason, not both" } }
}

/** An on-device model that answers a chat turn. Must never use the network. Null = abstain. */
interface LocalChatProvider {
    suspend fun answer(request: ChatRequest): ChatAnswer?
}
