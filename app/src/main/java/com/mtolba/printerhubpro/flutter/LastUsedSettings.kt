package com.mtolba.printerhubpro.flutter

/**
 * The bridge shape for "the settings a finished print used" (rows 50.4 and the quick-print tile).
 *
 * Every setting is nullable and null means NOT RECORDED. It is never a value the printer reported
 * and never a default: the stored job row writes quality UNKNOWN and paperSource AUTO as null, so a
 * null here must be shown by the UI as "not recorded", not as "Auto" or "Normal".
 *
 * [confirmed] is the caller's answer to "did the engine confirm this job at the confirmed stage".
 * It is NOT derived from lifecycleState COMPLETED, which is set at acceptance (34.2). A job that was
 * only accepted is not offered as a "last successful" one: [toBridgeMap] returns null for it.
 */
data class LastUsedSettings(
    val printerId: String,
    val documentKind: String?,
    val confirmed: Boolean,
    val completedAtMs: Long?,
    val copies: Int?,
    val colorMode: String?,
    val duplex: Boolean?,
    val paperSize: String?,
    val quality: String?,
    val orientation: String?,
    val margins: String?,
    val paperSource: String?,
    val pageRange: String?,
    val mediaType: String?
) {
    /** The map the channel returns, or null when this job must not be offered as a last success. */
    fun toBridgeMap(): Map<String, Any?>? {
        if (!confirmed) return null
        return mapOf(
            "printerId" to printerId,
            "documentKind" to documentKind,
            "success" to true,
            "completedAtMs" to completedAtMs,
            "settings" to mapOf(
                "copies" to copies,
                "colorMode" to colorMode,
                "duplex" to duplex,
                "paperSize" to paperSize,
                "quality" to quality,
                "orientation" to orientation,
                "margins" to margins,
                "paperSource" to paperSource,
                "pageRange" to pageRange,
                "mediaType" to mediaType
            )
        )
    }
}
