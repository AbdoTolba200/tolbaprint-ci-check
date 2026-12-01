package com.mtolba.printerhubpro.brain.consent

import android.content.Context

/**
 * Consent record in a small SharedPreferences file. It is not a secret, so it is
 * not encrypted, but it is excluded from backup and device transfer: consent must
 * never be restored onto a device where the user did not give it, and the key it
 * refers to does not survive a restore anyway.
 *
 * Fail closed: a missing, partial or unreadable record is "no consent".
 */
class PrefsConsentStore(
    context: Context,
    private val requiredClasses: Set<CloudDataClass> = CloudDataClass.values().toSet()
) : CloudConsentStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun record(): ConsentRecord? {
        return runCatching {
            if (!prefs.contains(K_VERSION)) return null
            val provider = prefs.getString(K_PROVIDER, "").orEmpty()
            val classes = prefs.getString(K_CLASSES, "").orEmpty()
                .split(',')
                .mapNotNull { name -> CloudDataClass.values().firstOrNull { it.name == name.trim() } }
                .toSet()
            if (provider.isBlank() || classes.isEmpty()) return null
            ConsentRecord(
                version = prefs.getInt(K_VERSION, 0),
                grantedAtMs = prefs.getLong(K_GRANTED_AT, 0L),
                providerId = provider,
                dataClasses = classes
            )
        }.getOrNull()
    }

    override fun grant(providerId: String, classes: Set<CloudDataClass>, nowMs: Long): Boolean {
        if (providerId.isBlank() || classes.isEmpty() || nowMs <= 0L) return false
        val ok = runCatching {
            prefs.edit()
                .putInt(K_VERSION, ConsentPolicy.CURRENT_VERSION)
                .putLong(K_GRANTED_AT, nowMs)
                .putString(K_PROVIDER, providerId)
                .putString(K_CLASSES, classes.joinToString(",") { it.name })
                .commit()
        }.getOrDefault(false)
        if (!ok) return false
        val back = record()
        return back != null && back.providerId == providerId && back.dataClasses == classes
    }

    override fun revoke(): Boolean {
        val ok = runCatching { prefs.edit().clear().commit() }.getOrDefault(false)
        return ok && record() == null
    }

    // The record is bound to one provider. The gateway also checks it against the active provider.
    // False when there is no record, or when the stored version is below the current one.
    override fun isCloudAllowed(): Boolean =
        runCatching { ConsentPolicy.isAllowed(record(), requiredClasses) }.getOrDefault(false)

    override fun consentVersion(): Int = record()?.version ?: 0

    companion object {
        const val PREFS_NAME = "tolbaprint_cloud_consent"
        private const val K_VERSION = "version"
        private const val K_GRANTED_AT = "grantedAtMs"
        private const val K_PROVIDER = "providerId"
        private const val K_CLASSES = "dataClasses"
    }
}
