package com.mtolba.printerhubpro.ai

import com.mtolba.printerhubpro.model.AppSettings

class AiService(
    private val providers: Map<String, AiProvider>,
    private val settingsRepository: AiSettingsRepository,
    private val availabilityService: AiAvailabilityService,
    private val promptBuilder: AiPromptBuilder,
    private val responseSanitizer: AiResponseSanitizer,
    private val auditLogger: AiAuditLogger
) {

    suspend fun checkHealth(settings: AppSettings, traceId: String = newAiTraceId("AI_HEALTH")): AiAvailabilitySnapshot {
        val runtime = availabilityService.runtimeConfig(settings)
        val provider = providers[runtime.providerId]
        val preliminary = availabilityService.evaluate(settings, health = null)
        if (!preliminary.enabled || !preliminary.hasApiKey || provider == null) {
            auditLogger.logAvailability(traceId, preliminary)
            return preliminary.copy(lastCheckedAt = System.currentTimeMillis())
        }
        val apiKey = settingsRepository.readApiKey(runtime.providerId)
        if (apiKey.isBlank()) {
            val unavailable = preliminary.copy(
                available = false,
                healthy = false,
                reason = "API key is missing for provider '${runtime.providerId}'."
            )
            auditLogger.logAvailability(traceId, unavailable)
            return unavailable
        }
        val health = provider.healthCheck(apiKey, runtime.timeoutMs, traceId)
        val availability = availabilityService.evaluate(settings, health)
        auditLogger.logAvailability(traceId, availability)
        return availability
    }

    suspend fun explain(
        settings: AppSettings,
        request: AiExplainRequest,
        traceId: String = newAiTraceId("AI_EXPLAIN")
    ): Result<AiExplainResponse> {
        val prompt = promptBuilder.explain(request)
        return completeWithRetries(settings, "explain", prompt, traceId, AiResponseMode.JSON)
            .map { providerResult ->
                responseSanitizer.explain(providerResult.content, providerResult.providerId, traceId, providerResult.latencyMs)
            }
    }

    suspend fun suggest(
        settings: AppSettings,
        request: AiSuggestRequest,
        traceId: String = newAiTraceId("AI_SUGGEST")
    ): Result<AiSuggestResponse> {
        val prompt = promptBuilder.suggest(request)
        return completeWithRetries(settings, "suggest", prompt, traceId, AiResponseMode.JSON)
            .map { providerResult ->
                responseSanitizer.suggest(providerResult.content, providerResult.providerId, traceId, providerResult.latencyMs)
            }
    }

    suspend fun troubleshoot(
        settings: AppSettings,
        request: AiTroubleshootRequest,
        traceId: String = newAiTraceId("AI_TROUBLE")
    ): Result<AiTroubleshootResponse> {
        val prompt = promptBuilder.troubleshoot(request)
        return completeWithRetries(settings, "troubleshoot", prompt, traceId, AiResponseMode.JSON)
            .map { providerResult ->
                responseSanitizer.troubleshoot(providerResult.content, providerResult.providerId, traceId, providerResult.latencyMs)
            }
    }

    suspend fun chat(
        settings: AppSettings,
        request: AiChatRequest,
        traceId: String = newAiTraceId("AI_CHAT")
    ): Result<AiChatResponse> {
        val prompt = promptBuilder.chat(request)
        return completeWithRetries(settings, "chat", prompt, traceId, AiResponseMode.TEXT)
            .map { providerResult ->
                responseSanitizer.chat(providerResult.content, providerResult.providerId, traceId, providerResult.latencyMs)
            }
    }

    private suspend fun completeWithRetries(
        settings: AppSettings,
        requestType: String,
        prompt: String,
        traceId: String,
        responseMode: AiResponseMode
    ): Result<ProviderResponseEnvelope> {
        val runtime = availabilityService.runtimeConfig(settings)
        if (!runtime.enabled) {
            return Result.failure(IllegalStateException("AI is disabled."))
        }
        val provider = providers[runtime.providerId]
            ?: return Result.failure(IllegalStateException("Provider '${runtime.providerId}' not supported."))
        val apiKey = settingsRepository.readApiKey(runtime.providerId)
        if (apiKey.isBlank()) {
            return Result.failure(IllegalStateException("API key is missing for provider '${runtime.providerId}'."))
        }
        if (!runtime.allowRawDocumentContent && prompt.contains("document-content", ignoreCase = true)) {
            return Result.failure(IllegalStateException("Raw document content cannot be sent to AI."))
        }

        var lastError = "Unknown AI error"
        val attempts = runtime.retryCount + 1
        for (attempt in 1..attempts) {
            auditLogger.logRequest(traceId, provider.id, requestType, prompt)
            val completion = provider.complete(
                apiKey = apiKey,
                prompt = prompt,
                timeoutMs = runtime.timeoutMs,
                traceId = traceId,
                responseMode = responseMode
            )
            auditLogger.logCompletion(
                traceId = traceId,
                providerId = provider.id,
                requestType = requestType,
                ok = completion.ok,
                latencyMs = completion.latencyMs,
                statusCode = completion.statusCode,
                errorMessage = completion.errorMessage
            )
            if (completion.ok && completion.content.isNotBlank()) {
                return Result.success(
                    ProviderResponseEnvelope(
                        providerId = provider.id,
                        content = completion.content,
                        latencyMs = completion.latencyMs
                    )
                )
            }
            lastError = completion.errorMessage.ifBlank { "Provider returned empty response." }
            if (attempt < attempts) continue
        }
        return Result.failure(IllegalStateException(lastError))
    }

    private data class ProviderResponseEnvelope(
        val providerId: String,
        val content: String,
        val latencyMs: Long
    )
}
