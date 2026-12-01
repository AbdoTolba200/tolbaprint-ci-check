package com.mtolba.printerhubpro.ai

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Result of reading a stored key. Unreadable is not the same as absent: the UI asks for the key again. */
sealed class AiKeyState {
    object Absent : AiKeyState()
    object Unreadable : AiKeyState()
    class Present(internal val value: String) : AiKeyState() {
        // Never print the key, even by accident in a log line or an exception message.
        override fun toString(): String = "Present(***)"
    }
}

class AiSecureStore(private val context: Context) {

    @Volatile
    private var cached: SharedPreferences? = null

    // Fail closed: if the Keystore or the encrypted file cannot be opened, there is no
    // fallback to plain storage. Callers see Unreadable and nothing is sent.
    private fun openPrefs(): SharedPreferences? {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: runCatching {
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
            }.getOrNull()?.also { cached = it }
        }
    }

    fun readKey(providerId: String): AiKeyState {
        val prefs = openPrefs() ?: return AiKeyState.Unreadable
        return try {
            val name = providerKey(providerId)
            if (!prefs.contains(name)) return AiKeyState.Absent
            val value = prefs.getString(name, "")?.trim().orEmpty()
            if (value.isEmpty()) AiKeyState.Absent else AiKeyState.Present(value)
        } catch (e: Exception) {
            AiKeyState.Unreadable
        }
    }

    fun hasApiKey(providerId: String): Boolean = readKey(providerId) is AiKeyState.Present

    fun getApiKey(providerId: String): String {
        return (readKey(providerId) as? AiKeyState.Present)?.value.orEmpty()
    }

    fun saveApiKey(providerId: String, apiKey: String): Result<Unit> {
        val normalized = apiKey.trim()
        if (normalized.isEmpty()) return clearApiKey(providerId)
        if (normalized.length > MAX_KEY_LENGTH || normalized.any { it.isWhitespace() || it.isISOControl() }) {
            return Result.failure(IllegalArgumentException("API key format is not valid."))
        }
        val prefs = openPrefs()
            ?: return Result.failure(IllegalStateException("Secure storage is unavailable."))
        // Exceptions from the storage layer are replaced with fixed text: the key must not
        // travel in any message that reaches a log or the UI.
        val written = runCatching { prefs.edit().putString(providerKey(providerId), normalized).commit() }
            .getOrDefault(false)
        if (!written) return Result.failure(IllegalStateException("Secure storage write failed."))
        val back = readKey(providerId)
        return if (back is AiKeyState.Present && back.value == normalized) {
            Result.success(Unit)
        } else {
            runCatching { prefs.edit().remove(providerKey(providerId)).commit() }
            Result.failure(IllegalStateException("Secure storage could not confirm the key."))
        }
    }

    fun clearApiKey(providerId: String): Result<Unit> {
        val prefs = openPrefs()
            ?: return Result.failure(IllegalStateException("Secure storage is unavailable."))
        val ok = runCatching { prefs.edit().remove(providerKey(providerId)).commit() }.getOrDefault(false)
        return if (ok) Result.success(Unit) else Result.failure(IllegalStateException("Secure storage write failed."))
    }

    /**
     * For an unreadable store (for example after a restore or a Keystore reset): delete the
     * file so the user can type the key again. The old values cannot be decrypted anyway.
     */
    fun resetUnreadable(): Boolean {
        synchronized(this) {
            cached = null
            return runCatching { context.deleteSharedPreferences(PREFS_NAME) }.getOrDefault(false)
        }
    }

    private fun providerKey(providerId: String): String {
        val normalized = providerId.trim().lowercase().replace(Regex("[^a-z0-9_]+"), "_")
        return "api_key_$normalized"
    }

    companion object {
        private const val PREFS_NAME = "tolbaprint_ai_secure"
        private const val MAX_KEY_LENGTH = 512
    }
}
