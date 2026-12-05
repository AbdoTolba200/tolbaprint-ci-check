package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 46.3 update path against a FAKE source. Proves: the overlay is applied only when valid and newer, any failure leaves
 * the bundled catalog exactly as it was, and a hung fetch is abandoned at the deadline. Does NOT prove: the real URL,
 * HTTPS, a device run, or contribution review (not built). Written, not compiled, not run.
 */
class Row46_3CatalogOverlayTest {
    private fun doc(ver: Int, schema: Int = 1, vararg models: String) =
        """{"schemaVersion":$schema,"catalogVersion":$ver,"vendors":[],"models":[${models.joinToString(",")}]}"""
    private fun m(v: String, n: String, extra: String = "") = """{"vendor":"$v","canonicalName":"$n","aliases":["$n"]$extra}"""
    private val bundled = doc(2, 1, m("HP", "A"), m("Brother", "B"))

    @Test fun newerRemoteReplacesAndAddsAndKeepsBundledOnly() {
        val remote = doc(3, 1, m("hp", "a", ""","deviceId":"MFG:HP;MDL:A;""""), m("Canon", "C"))
        val out = CatalogOverlay.resolve(bundled, { remote })
        val cat = PrinterKnowledgeCatalog.fromJson(out)
        assertEquals(3, cat.allModels().size)
        assertNotNull(cat.findByDeviceId("MFG:HP;MDL:A;"))
        assertEquals(3, CatalogOverlay.catalogVersion(out))
        assertNotNull(cat.bestModelMatch("B"))
    }

    @Test fun failureTimeoutGarbageOldSameWrongSchemaAllKeepBundled() {
        val cases = listOf<CatalogOverlay.Source?>(
            null, CatalogOverlay.Source { null }, CatalogOverlay.Source { error("offline") },
            CatalogOverlay.Source { "not json" }, CatalogOverlay.Source { doc(1, 1, m("X", "Y")) },
            CatalogOverlay.Source { doc(2, 1, m("X", "Y")) }, CatalogOverlay.Source { doc(9, 2, m("X", "Y")) },
            CatalogOverlay.Source { """{"schemaVersion":1,"catalogVersion":9}""" },
        )
        for (s in cases) assertEquals(bundled, CatalogOverlay.resolve(bundled, s, 500))
    }

    @Test fun hungFetchIsAbandonedAtTheDeadline() {
        val t0 = System.nanoTime()
        val out = CatalogOverlay.resolve(bundled, { Thread.sleep(10_000); doc(9, 1, m("X", "Y")) }, 300)
        assertEquals(bundled, out)
        assertTrue("returned in ${(System.nanoTime() - t0) / 1_000_000} ms", (System.nanoTime() - t0) < 3_000_000_000L)
    }

    @Test fun entriesWithoutCompanyOrModelAreIgnored() {
        val out = CatalogOverlay.resolve(bundled, { doc(3, 1, """{"vendor":"","canonicalName":"Z"}""", m("Canon", "C")) })
        assertEquals(3, PrinterKnowledgeCatalog.fromJson(out).allModels().size)
    }

    @Test fun cachedRemoteWorksOfflineAndNewerFetchWinsOverIt() {
        val cached = doc(3, 1, m("Canon", "C"))
        assertEquals(3, PrinterKnowledgeCatalog.fromJson(CatalogOverlay.resolve(bundled, null, 100, cached)).allModels().size)
        val out = CatalogOverlay.resolve(bundled, { doc(4, 1, m("Epson", "E")) }, 500, cached)
        assertEquals(4, CatalogOverlay.catalogVersion(out)); assertEquals(4, PrinterKnowledgeCatalog.fromJson(out).allModels().size)
    }

    @Test fun acceptableOnlyForValidNewerRemote() {
        assertNotNull(CatalogOverlay.acceptable(bundled, doc(3, 1, m("Canon", "C"))))
        assertNull(CatalogOverlay.acceptable(bundled, doc(2, 1, m("Canon", "C"))))
        assertNull(CatalogOverlay.acceptable(bundled, null))
    }
}
