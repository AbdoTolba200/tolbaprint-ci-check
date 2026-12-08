package com.mtolba.printerhubpro.core.catalog

/**
 * When a catalog refresh is due, as a pure function of what is on disk and the clock. No file IO, no executor, no
 * network, so the rule that decides whether the app goes to the network can be tested on its own rather than only
 * through a fake download.
 *
 * The rule it implements, unchanged from the catalog client that owned it before: the first run downloads (nothing is
 * installed), a good check is repeated 30 days later, and a failure backs off 1, 2, 4 days, capped at 7.
 *
 * What the backoff is for, so it does not get "simplified" away: this is asked on every printer contact, so without a
 * backoff a device that cannot reach the catalog would start a download every time a printer is seen, on a connection
 * the user pays for. The cap is the other half and matters just as much: the backoff doubles, so an uncapped one
 * reaches weeks and then months, and a device that failed a few times stops looking for a new catalog at all while it
 * quietly goes stale. One try a week, forever, is the point. Do not drop the cap, and do not shorten the hold after a
 * good check, without a test that says what happens to a prepaid connection when you do.
 */
object CatalogRefreshPolicy {
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val REFRESH_AFTER_MS = 30 * DAY_MS
    const val MAX_BACKOFF_MS = 7 * DAY_MS

    /**
     * [fetchedAt] is the last successful download, [lastAttemptAt] the last try of any kind, and [failures] the
     * consecutive failures since the last success. A fresh install is due because [installed] is false, whatever the
     * timestamps say; after that the backoff decides whether a retry is allowed yet.
     */
    fun isDue(installed: Boolean, fetchedAt: Long, lastAttemptAt: Long, failures: Int, nowMs: Long): Boolean {
        val backoff = if (failures <= 0) 0L else minOf(MAX_BACKOFF_MS, DAY_MS shl (failures - 1).coerceAtMost(3))
        if (nowMs - lastAttemptAt < backoff) return false
        return !installed || nowMs - fetchedAt >= REFRESH_AFTER_MS
    }

    /**
     * Whole days still to wait before the next attempt, for the card that says when the next check is.
     *
     * Null when nothing is being waited for: no failure, no attempt recorded, or a backoff that has already
     * run out. Zero would be a sentence about a delay that is over, and the card would print it.
     */
    fun retryInDays(failures: Int, lastAttemptAt: Long, nowMs: Long): Int? {
        if (failures <= 0 || lastAttemptAt <= 0) return null
        val backoff = minOf(MAX_BACKOFF_MS, DAY_MS shl (failures - 1).coerceAtMost(3))
        val remaining = lastAttemptAt + backoff - nowMs
        if (remaining <= 0) return null
        return ((remaining + DAY_MS - 1) / DAY_MS).toInt()
    }
}
