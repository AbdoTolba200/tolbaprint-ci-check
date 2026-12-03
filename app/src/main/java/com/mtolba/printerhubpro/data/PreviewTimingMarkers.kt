package com.mtolba.printerhubpro.data

/**
 * Spec 47.2: first preview page within 1 s for a 50-page PDF. This is only the clock. Nothing
 * calls it yet: the PREVIEW_PICKED call at document selection and the
 * PREVIEW_FIRST_PAGE_DRAWN call when the first page bitmap reaches the screen belong to the
 * preview/builder slices (Gap G2 in docs/PERFORMANCE_BUDGET.md). Until both are called on a
 * real device, the row stays "not measurable yet".
 *
 * Logs only the marker name and elapsed milliseconds, never a file name or content.
 */
class PreviewTimingMarkers(
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sink: (String) -> Unit = { android.util.Log.i(TAG, it) }
) {
    private var pickedAtMs: Long? = null

    fun picked() {
        pickedAtMs = nowMs()
        sink("PREVIEW_PICKED")
    }

    /** Returns elapsed ms since [picked], or null when no pick was recorded. Logs once per pick. */
    fun firstPageDrawn(): Long? {
        val start = pickedAtMs ?: return null
        pickedAtMs = null
        val elapsed = nowMs() - start
        sink("PREVIEW_FIRST_PAGE_DRAWN elapsedMs=$elapsed")
        return elapsed
    }

    companion object {
        const val TAG = "TolbaPreviewTiming"
        const val BUDGET_MS = 1_000L
    }
}
