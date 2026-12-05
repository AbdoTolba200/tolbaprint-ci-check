package com.mtolba.printerhubpro.ai

class AiSettingsRepository(
    private val secureStore: AiSecureStore
) {

    fun hasStoredApiKey(providerId: String): Boolean = secureStore.hasApiKey(providerId)

    fun readApiKey(providerId: String): String = secureStore.getApiKey(providerId)

    fun saveApiKey(providerId: String, apiKey: String): Result<Unit> = secureStore.saveApiKey(providerId, apiKey)

    fun clearApiKey(providerId: String): Result<Unit> = secureStore.clearApiKey(providerId)

    /** Deletes the whole store when it cannot be opened, so the user can type a key again. */
    fun resetUnreadable(): Boolean = secureStore.resetUnreadable()

    fun keyState(providerId: String): AiKeyState = secureStore.readKey(providerId)

    // The key is never echoed back, not even partly. Only the fixed dots tell the user a key is saved.
    fun maskedKeyPreview(providerId: String): String {
        return if (secureStore.hasApiKey(providerId)) "••••••••" else ""
    }
}
