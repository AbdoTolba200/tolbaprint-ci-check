package com.mtolba.printerhubpro.core.catalog

/**
 * What the catalog-provenance card is allowed to say, as facts and nulls.
 *
 * The Dart side (`flutter_ui/lib/src/models/catalog_info.dart`) decides every sentence and reads every number
 * from this payload, so this file invents nothing: a count that is unknown is null here and the card drops the
 * line rather than showing a hole. In particular a catalog that is not there has no count, which is not the
 * same statement as a catalog with zero models.
 */
data class CatalogInfoFacts(
    val inUse: InUse,
    val identities: Int?,
    val bundledIdentities: Int?,
    val zipSha256: String?,
    val fetchedAtMs: Long?,
    val lastAttempt: LastAttempt?
) {
    /** Which catalog answers lookups right now. Wire values are the contract's own. */
    enum class InUse(val wire: String) { INSTALLED("installed"), BUNDLED("bundled"), NONE("none") }

    /**
     * The last check. [retryInDays] is only ever set after a failure, and only while the backoff still holds:
     * once the next attempt is allowed there is nothing to wait for, and saying "tomorrow" then would be a
     * sentence about a delay that is already over.
     */
    data class LastAttempt(val failed: Boolean, val atMs: Long?, val retryInDays: Int?)

    companion object {
        /** Nothing usable on the device, and nothing known about a check: every number stays null. */
        val NONE = CatalogInfoFacts(InUse.NONE, null, null, null, null, null)
    }
}

/** The `getCatalogInfo` payload, built here so a unit test can read it without an Activity or a device. */
object CatalogInfoPayload {

    fun toMap(facts: CatalogInfoFacts): Map<String, Any?> = mapOf(
        "inUse" to facts.inUse.wire,
        "identities" to facts.identities,
        "bundledIdentities" to facts.bundledIdentities,
        "zipSha256" to facts.zipSha256,
        "sha256Short" to facts.zipSha256?.take(8),
        "fetchedAt" to isoUtc(facts.fetchedAtMs),
        "lastAttempt" to facts.lastAttempt?.let { attempt ->
            mapOf(
                "outcome" to if (attempt.failed) "failed" else "ok",
                "at" to isoUtc(attempt.atMs),
                "retryInDays" to attempt.retryInDays
            )
        }
    )

    /** ISO-8601 UTC, which is what `DateTime.tryParse` on the Dart side reads. Zero and negatives mean "never". */
    fun isoUtc(ms: Long?): String? = ms?.takeIf { it > 0 }?.let { java.time.Instant.ofEpochMilli(it).toString() }
}
