package com.mtolba.printerhubpro.core.catalog

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class OpenPrintingCatalogTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeHttp(var zip: ByteArray?, var manifest: String?, var etag: String? = "\"v1\"") : CatalogHttp {
        var calls = 0; var fail = false; var lastIfNoneMatch: String? = null
        override fun get(url: String, ifNoneMatch: String?, maxBytes: Int): CatalogHttpResult {
            calls++
            if (fail) throw IOException("offline")
            if (url.endsWith(CatalogArchive.ZIP_NAME)) {
                lastIfNoneMatch = ifNoneMatch
                if (ifNoneMatch != null && ifNoneMatch == etag) return CatalogHttpResult(304, null, etag)
                return CatalogHttpResult(200, zip, etag)
            }
            return CatalogHttpResult(200, manifest?.toByteArray(), null)
        }
    }

    private var clock = 1_000_000_000L
    private val good = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles())
    private fun catalog(http: CatalogHttp) = OpenPrintingCatalog(File(tmp.root, "cat"), http, listOf("https://x/"), { clock })
    private val epson = listOf(CatalogIdentityInput(CatalogTier.DEVICE_ID, "Epson", "XP-4100"))
    private val none = LiveObservation(null, null, null)

    @Test fun firstRunOfflineIsGenericAndNeverThrows() {
        val http = FakeHttp(null, null).also { it.fail = true }
        val c = catalog(http)
        assertEquals(RefreshOutcome.FAILED, c.refreshIfDue())
        assertEquals(CatalogState.GENERIC_NO_CATALOG, c.lookup(epson, none).state)
        assertFalse(c.isInstalled())
    }

    @Test fun failedAttemptBacksOffInsteadOfRetryingEveryLaunch() {
        val http = FakeHttp(null, null).also { it.fail = true }
        val c = catalog(http)
        c.refreshIfDue(); val after = http.calls
        clock += 60_000
        assertEquals(RefreshOutcome.NOT_DUE, c.refreshIfDue()); assertEquals(after, http.calls)
        clock += OpenPrintingCatalog.DAY_MS
        assertEquals(RefreshOutcome.FAILED, c.refreshIfDue())
        assertTrue(http.calls > after)
    }

    @Test fun installsThenAnswersFromDiskWithoutTheNetwork() {
        val http = FakeHttp(good.first, good.second)
        val c = catalog(http)
        assertEquals(RefreshOutcome.INSTALLED, c.refreshIfDue())
        val calls = http.calls
        http.fail = true
        val r = c.lookup(epson, LiveObservation(true, true, null))
        assertEquals(CatalogState.MODEL_PROFILE, r.state)
        assertEquals("epson-xp-4100-series", r.profile!!.id)
        assertEquals(calls, http.calls)
    }

    @Test fun modelWithNoProfileOrAmbiguousIsGeneric() {
        val c = catalog(FakeHttp(good.first, good.second)); c.refreshIfDue()
        assertEquals(CatalogState.GENERIC_NO_MATCH, c.lookup(listOf(CatalogIdentityInput(CatalogTier.DEVICE_ID, "Epson", "Nope")), none).state)
        assertEquals(CatalogState.GENERIC_AMBIGUOUS, c.lookup(listOf(CatalogIdentityInput(CatalogTier.DEVICE_ID, "Ricoh", "Twin 100")), none).state)
    }

    @Test fun mismatchingProfileIsDroppedForThatPrinter() {
        val c = catalog(FakeHttp(good.first, good.second)); c.refreshIfDue()
        val logged = ArrayList<String>()
        val c2 = OpenPrintingCatalog(File(tmp.root, "cat"), FakeHttp(null, null), listOf("https://x/"), { clock }, { logged.add(it) })
        val r = c2.lookup(epson, LiveObservation(colour = false, duplex = null, trays = null))
        assertEquals(CatalogState.GENERIC_DROPPED, r.state); assertNull(r.profile)
        assertTrue(logged.single().contains("epson-xp-4100-series") && logged.single().contains("colour"))
    }

    @Test fun trayMapOnlyWhenTheCheckComparedSomething() {
        val c = catalog(FakeHttp(good.first, good.second)); c.refreshIfDue()
        assertFalse(c.lookup(epson, none).trayMapAllowed)
        assertTrue(c.lookup(epson, LiveObservation(true, null, null)).trayMapAllowed)
    }

    @Test fun refreshWaitsThirtyDaysThenUsesConditionalGet() {
        val http = FakeHttp(good.first, good.second)
        val c = catalog(http); c.refreshIfDue()
        clock += 29 * OpenPrintingCatalog.DAY_MS
        assertEquals(RefreshOutcome.NOT_DUE, c.refreshIfDue())
        clock += 2 * OpenPrintingCatalog.DAY_MS
        assertEquals(RefreshOutcome.NOT_MODIFIED, c.refreshIfDue())
        assertEquals("\"v1\"", http.lastIfNoneMatch)
        assertEquals(CatalogState.MODEL_PROFILE, c.lookup(epson, none).state)
    }

    @Test fun failedVerificationOnRefreshKeepsTheOldCopy() {
        val http = FakeHttp(good.first, good.second)
        val c = catalog(http); c.refreshIfDue()
        val bad = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles(), tamper = true)
        http.zip = bad.first; http.manifest = bad.second; http.etag = "\"v2\""
        clock += 31 * OpenPrintingCatalog.DAY_MS
        assertEquals(RefreshOutcome.FAILED, c.refreshIfDue())
        assertEquals(CatalogState.MODEL_PROFILE, c.lookup(epson, none).state)
    }

    @Test fun corruptShardOrIndexOnDiskIsGenericNotACrash() {
        val c = catalog(FakeHttp(good.first, good.second)); c.refreshIfDue()
        File(tmp.root, "cat/live/shards/epson.json").writeText("{broken")
        assertEquals(CatalogState.GENERIC_NO_MATCH, c.lookup(epson, none).state)
        File(tmp.root, "cat/live/index.json").writeText("{broken")
        val fresh = OpenPrintingCatalog(File(tmp.root, "cat"), FakeHttp(null, null), listOf("https://x/"), { clock })
        assertEquals(CatalogState.GENERIC_NO_CATALOG, fresh.lookup(epson, none).state)
    }

    @Test fun deviceVerifiedStateNeedsBothTheFlagAndAConsistentCheck() {
        val (id, o) = CatalogTestSupport.profile("Epson", "XP-4100 Series", specificity = "device_verified", verified = true)
        val files = CatalogTestSupport.sampleFiles() + ("shards/epson.json" to CatalogTestSupport.shardJson("Epson", id to o).toByteArray())
        val a = CatalogTestSupport.archive(files)
        val c = catalog(FakeHttp(a.first, a.second)); c.refreshIfDue()
        assertEquals(CatalogState.MODEL_PROFILE, c.lookup(epson, none).state)
        assertEquals(CatalogState.VERIFIED_PROFILE, c.lookup(epson, LiveObservation(true, null, null)).state)
    }
}
