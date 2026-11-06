package com.mtolba.printerhubpro.ai

enum class AiResponseMode {
    JSON,
    TEXT
}

data class AiProviderHealth(
    val ok: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val message: String
)

data class AiProviderCompletion(
    val ok: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val content: String,
    val errorMessage: String = ""
)

interface AiProvider {
    val id: String
    suspend fun healthCheck(apiKey: String, timeoutMs: Int, traceId: String): AiProviderHealth
    suspend fun complete(
        apiKey: String,
        prompt: String,
        timeoutMs: Int,
        traceId: String,
        responseMode: AiResponseMode = AiResponseMode.JSON
    ): AiProviderCompletion
}
