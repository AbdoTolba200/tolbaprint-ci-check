package com.mtolba.printerhubpro.scan

/**
 * 16a item 3/4, moved out of [EslScanTransport] in 16a7: the outcome of one eSCL scan, as one value
 * the UI reads by key.
 *
 * [dpiUsed] is the dpi the scanner was actually asked for, and is 0 when nothing was planned (the
 * host checks failed before a plan existed). [adjustedFrom] is the dpi the user asked for, non-null
 * only when a different one was used. [suggestedDpi] is advice attached to a refusal: a dpi this
 * scanner does offer, never one it does not.
 *
 * It lives in its own file so the map the UI receives can be built and tested without Android.
 */
data class DocumentResult(
    val available: Boolean,
    val ok: Boolean,
    val outputPath: String = "",
    val contentType: String = "",
    val bytes: Long = 0,
    val pages: Int = 0,
    val reason: String = "",
    val dpiUsed: Int = 0,
    val adjustedFrom: Int? = null,
    val suggestedDpi: Int? = null
) {
    /**
     * The Flutter result map. Built in one place so no branch can forget a key: every scan result,
     * including the early "host is not reachable" and "capabilities unavailable" ones, goes through
     * here and carries the same keys.
     */
    fun toBridgeMap(): Map<String, Any?> = mapOf(
        KEY_AVAILABLE to available,
        KEY_OK to ok,
        KEY_OUTPUT_PATH to outputPath,
        KEY_CONTENT_TYPE to contentType,
        KEY_BYTES to bytes,
        KEY_PAGES to pages,
        KEY_REASON to reason,
        KEY_DPI_USED to dpiUsed,
        KEY_ADJUSTED_FROM to adjustedFrom,
        KEY_SUGGESTED_DPI to suggestedDpi
    )

    companion object {
        const val KEY_AVAILABLE = "available"
        const val KEY_OK = "ok"
        const val KEY_OUTPUT_PATH = "outputPath"
        const val KEY_CONTENT_TYPE = "contentType"
        const val KEY_BYTES = "bytes"
        const val KEY_PAGES = "pages"
        const val KEY_REASON = "reason"

        /** Mirrored by `FlutterUiBridgeContract.ARG_DPI_USED`, `ARG_ADJUSTED_FROM`, `ARG_SUGGESTED_DPI`. */
        const val KEY_DPI_USED = "dpiUsed"
        const val KEY_ADJUSTED_FROM = "adjustedFrom"
        const val KEY_SUGGESTED_DPI = "suggestedDpi"
    }
}
