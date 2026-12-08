package com.mtolba.printerhubpro.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `getCatalogInfo` payload, which the provenance card reads every number and every date from
 * (flutter_ui/lib/src/models/catalog_info.dart, CatalogInfoVm.fromMap).
 *
 * The rule these tests hold the payload to is the one that card was built around: a fact the app does not
 * know is null, never zero. "No catalog on this phone" and "a catalog with no models" are different
 * statements, and a zero here would make the card print the wrong one.
 */
class CatalogInfoPayloadTest {

    private val sha = "9f2c1d3e4b5a69788796a5b4c3d2e1f0" + "0a1b2c3d4e5f60718293a4b5c6d7e8f9"

    @Test
    fun installedCatalogCarriesTheCountTheHashAndTheDayItLanded() {
        val payload = CatalogInfoPayload.toMap(
            CatalogInfoFacts(
                inUse = CatalogInfoFacts.InUse.INSTALLED,
                identities = 6002,
                bundledIdentities = 11,
                zipSha256 = sha,
                fetchedAtMs = 1_797_000_000_000L,
                lastAttempt = CatalogInfoFacts.LastAttempt(failed = false, atMs = 1_797_000_000_000L, retryInDays = null)
            )
        )

        assertEquals("installed", payload["inUse"])
        assertEquals(6002, payload["identities"])
        assertEquals(11, payload["bundledIdentities"])
        assertEquals(sha, payload["zipSha256"])
        assertEquals(sha.take(8), payload["sha256Short"])
        assertEquals("2026-12-11T14:40:00Z", payload["fetchedAt"])

        @Suppress("UNCHECKED_CAST")
        val attempt = payload["lastAttempt"] as Map<String, Any?>
        assertEquals("ok", attempt["outcome"])
        assertEquals("2026-12-11T14:40:00Z", attempt["at"])
        // A check that succeeded is not waiting for a retry, and the card must not say it is.
        assertNull(attempt["retryInDays"])
    }

    @Test
    fun aFailedCheckCarriesTheWaitInWholeDays() {
        val payload = CatalogInfoPayload.toMap(
            CatalogInfoFacts(
                inUse = CatalogInfoFacts.InUse.BUNDLED,
                identities = 11,
                bundledIdentities = 11,
                zipSha256 = null,
                fetchedAtMs = null,
                lastAttempt = CatalogInfoFacts.LastAttempt(failed = true, atMs = 1_797_000_000_000L, retryInDays = 2)
            )
        )

        @Suppress("UNCHECKED_CAST")
        val attempt = payload["lastAttempt"] as Map<String, Any?>
        assertEquals("failed", attempt["outcome"])
        assertEquals(2, attempt["retryInDays"])
        // Nothing was ever downloaded, so there is no hash and no landing date to report.
        assertNull(payload["zipSha256"])
        assertNull(payload["sha256Short"])
        assertNull(payload["fetchedAt"])
    }

    @Test
    fun noCatalogIsNullCountsAndNotZeroes() {
        val payload = CatalogInfoPayload.toMap(CatalogInfoFacts.NONE)

        assertEquals("none", payload["inUse"])
        assertNull(payload["identities"])
        assertNull(payload["bundledIdentities"])
        assertNull(payload["zipSha256"])
        assertNull(payload["fetchedAt"])
        assertNull(payload["lastAttempt"])
        // The keys are present and empty, which is what Dart reads as "nothing to say"; a 0 here would be a
        // claim about a catalog that is not on the phone.
        assertTrue(payload.containsKey("identities"))
    }

    @Test
    fun neverIsNullRatherThanTheEpoch() {
        assertNull(CatalogInfoPayload.isoUtc(null))
        assertNull(CatalogInfoPayload.isoUtc(0L))
        assertNull(CatalogInfoPayload.isoUtc(-1L))
        assertEquals("1970-01-01T00:00:00.001Z", CatalogInfoPayload.isoUtc(1L))
    }
}
