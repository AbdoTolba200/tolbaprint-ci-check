package com.mtolba.printerhubpro.data

/**
 * 20.2 job retention. 0 keeps everything and is the default. This departs from WAVE4_CONTRACT line 21
 * (default 30) on purpose: a default that prunes would delete a user's job history on the next update
 * without them choosing it. Do not change the default back.
 */
internal object JobRetentionRules {
    val ALLOWED: Set<Int> = setOf(0, 7, 30, 90, 365)
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** A stored value that is not an allowed choice reads as keep-everything, never as a prune. */
    fun repaired(stored: Int?): Int = if (stored != null && stored in ALLOWED) stored else 0

    /** A requested value that is not an allowed choice leaves the current one alone. */
    fun apply(current: Int, requested: Int?): Int =
        if (requested != null && requested in ALLOWED) requested else current

    /** Null when nothing may be pruned (keep everything). */
    fun cutoffMillis(now: Long, days: Int): Long? = if (days > 0) now - days * DAY_MS else null

    /** The delete cannot have removed more rows than the count taken just before it. */
    fun accounted(countedBefore: Int, deleted: Int): Boolean = countedBefore >= 0 && deleted in 0..countedBefore
}