package com.mtolba.printerhubpro.brain.cloud

import com.mtolba.printerhubpro.ai.AiService
import com.mtolba.printerhubpro.model.AppSettings

/** Sends the already allow-listed prompt through the existing provider code. */
class AiServiceTransport(
    private val aiService: AiService,
    private val settings: suspend () -> AppSettings
) : CloudTransport {
    override suspend fun complete(requestType: String, prompt: String, timeoutMs: Long): String {
        return aiService.completeStructured(
            settings = settings(),
            requestType = requestType,
            prompt = prompt,
            timeoutMs = timeoutMs.toInt()
        ).getOrThrow()
    }
}
