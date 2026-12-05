package com.mtolba.printerhubpro.brain.consent

import com.mtolba.printerhubpro.brain.cloud.CloudSchemas

/**
 * Logic behind the three Flutter bridge methods for cloud consent. Pure Kotlin so it can be tested
 * without Android. FlutterFrontendActivity only reads the call arguments and returns the map.
 *
 * Shapes (see the bridge patch):
 * - getCloudConsentStatus -> {ok, accepted, acceptedVersion, currentVersion, providerId, needsReask}
 * - grantCloudConsent {providerId, version} -> {ok, accepted, acceptedVersion} or {ok:false, accepted:false, error}
 * - revokeCloudConsent -> {ok, accepted:false}
 */
class CloudConsentBridge(
    private val store: CloudConsentStore,
    /** Stores consent for the provider (PrinterRepository.grantCloudConsent). */
    private val saveConsent: (providerId: String) -> Boolean,
    /** Clears the key and withdraws consent (PrinterRepository.clearAiApiKey). True when it worked. */
    private val clearKeyAndConsent: (providerId: String) -> Boolean,
    private val currentVersion: Int = ConsentPolicy.CURRENT_VERSION,
    // The sheet lists the assistant classes too, so a grant has to cover all of them.
    private val required: Set<CloudDataClass> = CloudSchemas.assistantClasses
) {
    fun status(): Map<String, Any?> {
        val record = runCatching { store.record() }.getOrNull()
        val accepted = ConsentPolicy.isAllowed(record, required, currentVersion)
        return mapOf(
            "ok" to true,
            "accepted" to accepted,
            "acceptedVersion" to (record?.version ?: 0),
            "currentVersion" to currentVersion,
            "providerId" to (record?.providerId ?: ""),
            "needsReask" to (record != null && !accepted)
        )
    }

    fun grant(providerId: String?, version: Int?): Map<String, Any?> {
        val id = providerId?.trim().orEmpty()
        if (id.isEmpty()) return refused("choose a provider first")
        if (version != currentVersion) return refused("consent text changed")
        if (!saveConsent(id)) return refused("consent could not be saved")
        val record = runCatching { store.record() }.getOrNull()
        val accepted = ConsentPolicy.isAllowed(record, required, currentVersion)
        if (!accepted) return refused("consent could not be saved")
        return mapOf("ok" to true, "accepted" to true, "acceptedVersion" to (record?.version ?: 0))
    }

    /** [fallbackProviderId] is the provider in settings, used only when no record names one. */
    fun revoke(fallbackProviderId: String?): Map<String, Any?> {
        val recorded = runCatching { store.record()?.providerId }.getOrNull().orEmpty()
        val id = recorded.ifBlank { fallbackProviderId?.trim().orEmpty() }
        val cleared = if (id.isNotEmpty()) clearKeyAndConsent(id) else true
        val consentGone = runCatching { store.revoke() && store.record() == null }.getOrDefault(false)
        return mapOf("ok" to (cleared && consentGone), "accepted" to false)
    }

    private fun refused(reason: String): Map<String, Any?> =
        mapOf("ok" to false, "accepted" to false, "error" to reason)
}
