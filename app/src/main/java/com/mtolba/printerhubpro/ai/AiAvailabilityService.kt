package com.mtolba.printerhubpro.ai

import com.mtolba.printerhubpro.model.AppSettings

class AiAvailabilityService(
    private val aiSettingsRepository: AiSettingsRepository,
    private val providers: Map<String, AiProvider>
) {

    fun runtimeConfig(settings: AppSettings): AiRuntimeConfig {
        return AiRuntimeConfig(
            enabled = settings.aiEnabled,
            providerId = settings.aiProviderId.trim().ifBlank { DEFAULT_PROVIDER },
            timeoutMs = settings.aiTimeoutMs.coerceIn(1500, 30_000),
            retryCount = settings.aiRetryCount.coerceIn(0, 3),
            allowRawDocumentContent = settings.aiAllowRawDocumentContent
        )
    }

    fun evaluate(settings: AppSettings, health: AiProviderHealth? = null): AiAvailabilitySnapshot {
        val runtime = runtimeConfig(settings)
        val hasKey = aiSettingsRepository.hasStoredApiKey(runtime.providerId)
        val provider = providers[runtime.providerId]

        if (!runtime.enabled) {
            return AiAvailabilitySnapshot(
                enabled = false,
                optedIn = false,
                providerId = runtime.providerId,
                hasApiKey = hasKey,
                healthy = false,
                available = false,
                reason = "تم إيقاف الذكاء الاصطناعي من إعدادات المستخدم."
            )
        }
        if (runtime.providerId.isBlank()) {
            return AiAvailabilitySnapshot(
                enabled = true,
                optedIn = false,
                providerId = "",
                hasApiKey = false,
                healthy = false,
                available = false,
                reason = "لم يتم اختيار مزوّد بعد."
            )
        }
        if (provider == null) {
            return AiAvailabilitySnapshot(
                enabled = true,
                optedIn = true,
                providerId = runtime.providerId,
                hasApiKey = hasKey,
                healthy = false,
                available = false,
                reason = "المزوّد '${runtime.providerId}' غير مدعوم في هذا الإصدار."
            )
        }
        if (!hasKey) {
            return AiAvailabilitySnapshot(
                enabled = true,
                optedIn = true,
                providerId = runtime.providerId,
                hasApiKey = false,
                healthy = false,
                available = false,
                reason = "مفتاح API غير موجود للمزوّد الحالي."
            )
        }
        if (health == null) {
            return AiAvailabilitySnapshot(
                enabled = true,
                optedIn = true,
                providerId = provider.id,
                hasApiKey = true,
                healthy = false,
                available = false,
                reason = "لم يتم تشغيل فحص الجاهزية بعد."
            )
        }
        return AiAvailabilitySnapshot(
            enabled = true,
            optedIn = true,
            providerId = provider.id,
            hasApiKey = true,
            healthy = health.ok,
            available = health.ok,
            reason = health.message.ifBlank { if (health.ok) "سليم" else "المزوّد غير متاح" },
            lastCheckedAt = System.currentTimeMillis(),
            lastLatencyMs = health.latencyMs
        )
    }

    companion object {
        // No default cloud provider: nothing is preselected before the user picks one and
        // gives consent. A blank id never matches a provider, so no request can be built.
        const val DEFAULT_PROVIDER = ""
    }
}
