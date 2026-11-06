package com.mtolba.printerhubpro.data

/**
 * Pure-logic helpers that decide what gets persisted into the unified printer history tables
 * (job_events, supplies_history, diagnostics_history, discovery_history).
 *
 * Kept free of any Android framework imports (no org.json, no android.*) so the recording
 * decisions are unit-testable with plain JUnit, mirroring the project's other pure engines.
 */
object HistoryRecordMapper {

    /** Dedupe window for discovery records: one record per printerId per minute at most. */
    const val DISCOVERY_DEDUPE_WINDOW_MS: Long = 60_000L

    /** History retention: snapshots older than this are pruned on startup. */
    const val HISTORY_RETENTION_MS: Long = 30L * 24L * 60L * 60L * 1000L

    /**
     * A job event row is only worth storing on a REAL lifecycle transition.
     * Repeated reconciles that keep the same state (common every polling cycle) are noise.
     * Blank old state (first observation of the job) counts as a real transition.
     */
    fun shouldRecordJobEvent(oldState: String?, newState: String?): Boolean {
        val old = oldState.orEmpty().trim().uppercase()
        val new = newState.orEmpty().trim().uppercase()
        if (new.isBlank()) return false
        return old != new
    }

    /** Arabic, user-visible transition message used as the job event row's message. */
    fun jobEventTransitionMessage(oldState: String?, newState: String?): String {
        val old = oldState.orEmpty().trim().ifBlank { "غير معروفة" }
        val new = newState.orEmpty().trim().ifBlank { "غير معروفة" }
        return "تغيّرت حالة المهمة من $old إلى $new"
    }

    /**
     * Only snapshot supplies when the probe actually reported something:
     * - inkLevelsJson must contain at least one non-negative level (default is all -1),
     * - or trayStatusJson must be a non-empty JSON array (default is "[]").
     * Parsed with regex over raw JSON text so it stays pure Kotlin.
     */
    fun shouldRecordSupplySnapshot(inkLevelsJson: String?, trayStatusJson: String?): Boolean {
        if (hasReportedInkLevel(inkLevelsJson)) return true
        return hasReportedTrays(trayStatusJson)
    }

    fun hasReportedInkLevel(inkLevelsJson: String?): Boolean {
        val text = inkLevelsJson.orEmpty().trim()
        if (text.isBlank() || text == "{}") return false
        return listOf("K", "C", "M", "Y").any { key ->
            val match = Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(text)
            (match?.groupValues?.get(1)?.toIntOrNull() ?: -1) >= 0
        }
    }

    fun hasReportedTrays(trayStatusJson: String?): Boolean {
        val text = trayStatusJson.orEmpty().trim()
        if (text.length < 3) return false
        return text.startsWith("[") && text.endsWith("]")
    }

    /**
     * Dedupe rule for discovery records: same printerId recorded again inside the
     * dedupe window is skipped. Unknown last-recorded time (null or <= 0) is never a dup.
     */
    fun isDiscoveryDuplicate(
        lastRecordedAtMs: Long?,
        nowMs: Long,
        windowMs: Long = DISCOVERY_DEDUPE_WINDOW_MS
    ): Boolean {
        if (lastRecordedAtMs == null || lastRecordedAtMs <= 0L) return false
        if (nowMs < lastRecordedAtMs) return false
        return nowMs - lastRecordedAtMs < windowMs
    }

    /**
     * Classification of how the printer was found, stored in discovery_history.method.
     * Prefer the most specific channel present in the printer's discoveryChannels list.
     */
    fun discoveryMethodFor(discoveryChannels: String?, connectionType: String?): String {
        val channels = discoveryChannels.orEmpty()
            .split(',')
            .map { it.trim().uppercase() }
            .filter { it.isNotBlank() }
        return when {
            channels.contains("MDNS") -> "MDNS"
            channels.contains("LAN") -> "LAN_SCAN"
            channels.contains("WIFI_DIRECT") -> "WIFI_DIRECT"
            channels.contains("BLUETOOTH") -> "BLUETOOTH"
            channels.contains("USB") -> "USB"
            connectionType.orEmpty().trim().isNotBlank() -> "MANUAL"
            else -> "UNKNOWN"
        }
    }
}
