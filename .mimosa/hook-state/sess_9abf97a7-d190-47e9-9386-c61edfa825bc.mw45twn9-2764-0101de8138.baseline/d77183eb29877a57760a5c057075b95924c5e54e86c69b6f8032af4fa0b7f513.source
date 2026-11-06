package com.mtolba.printerhubpro.ai

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class AiSecureStore(private val context: Context) {

    private val prefs by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun hasApiKey(providerId: String): Boolean = getApiKey(providerId).isNotBlank()

    fun getApiKey(providerId: String): String {
        return runCatching { prefs.getString(providerKey(providerId), "")?.trim().orEmpty() }
            .getOrDefault("")
    }

    fun saveApiKey(providerId: String, apiKey: String): Result<Unit> {
        return runCatching {
            val normalized = apiKey.trim()
            val keyName = providerKey(providerId)
            if (normalized.isEmpty()) {
                prefs.edit().remove(keyName).apply()
            } else {
                prefs.edit().putString(keyName, normalized).apply()
            }
        }
    }

    fun clearApiKey(providerId: String): Result<Unit> {
        return runCatching { prefs.edit().remove(providerKey(providerId)).apply() }
    }

    private fun providerKey(providerId: String): String {
        val normalized = providerId.trim().lowercase().replace(Regex("[^a-z0-9_]+"), "_")
        return "api_key_$normalized"
    }

    companion object {
        private const val PREFS_NAME = "tolbaprint_ai_secure"
    }
}
