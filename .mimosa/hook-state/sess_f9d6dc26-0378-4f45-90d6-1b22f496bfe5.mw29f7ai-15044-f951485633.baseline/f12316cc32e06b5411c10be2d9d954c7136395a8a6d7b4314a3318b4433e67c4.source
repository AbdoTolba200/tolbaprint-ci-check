package com.mtolba.printerhubpro.ai

class AiSettingsRepository(
    private val secureStore: AiSecureStore
) {

    fun hasStoredApiKey(providerId: String): Boolean = secureStore.hasApiKey(providerId)

    fun readApiKey(providerId: String): String = secureStore.getApiKey(providerId)

    fun saveApiKey(providerId: String, apiKey: String): Result<Unit> = secureStore.saveApiKey(providerId, apiKey)

    fun clearApiKey(providerId: String): Result<Unit> = secureStore.clearApiKey(providerId)

    fun maskedKeyPreview(providerId: String): String {
        val key = readApiKey(providerId)
        if (key.length < 8) return ""
        return "${key.take(4)}••••${key.takeLast(2)}"
    }
}
