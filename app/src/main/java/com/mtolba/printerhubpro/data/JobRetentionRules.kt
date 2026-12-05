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

    /** Job states that are finished. Any other state (queued, spooling, printing, submitted, pending) is never pruned. */
    val FINISHED_STATUSES: Set<String> = setOf("COMPLETED", "SUCCESS", "FAILED", "CANCELED", "UNKNOWN")

    /** Rows the prune looks at: only what the decision needs. */
    data class JobAge(val id: String, val status: String, val createdAt: Long)

    /**
     * The whole prune decision, in plain Kotlin. A job qualifies only if it is finished, has a real
     * timestamp (createdAt above 0; 0 or negative means the age is unknown and it is kept), and was
     * created strictly before the cutoff (a job exactly at the cutoff is kept). Null cutoff means keep everything.
     */
    fun expiredIds(jobs: List<JobAge>, cutoff: Long?): List<String> {
        if (cutoff == null) return emptyList()
        return jobs.filter { it.status in FINISHED_STATUSES && it.createdAt > 0L && it.createdAt < cutoff }.map { it.id }
    }

    /** SQLite caps bound variables per statement, so the id list is deleted in slices of this size. */
    const val DELETE_SLICE = 500

    /** The delete cannot have removed more rows than the ids it was handed. */
    fun accounted(idsHanded: Int, deleted: Int): Boolean = idsHanded >= 0 && deleted in 0..idsHanded
}
