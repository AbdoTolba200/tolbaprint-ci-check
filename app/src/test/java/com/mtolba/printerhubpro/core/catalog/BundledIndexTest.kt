package com.mtolba.printerhubpro.core.catalog

import com.mtolba.printerhubpro.flutter.CatalogBridgeShapes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * The identity index bundled in the APK.
 *
 * Rules under test: it answers only while no downloaded catalog is installed; a downloaded index always decides,
 * including when it says it does not know the model; and the bundled index can never supply a capability, a count
 * or a part number, because it ships no profiles.
 */
class BundledIndexTest {
    @get:Rule val tmp = TemporaryFolder()

    private val none = LiveObservation(null, null, null)
    private val hp = listOf(CatalogIdentityInput(CatalogTier.DEVICE_REPORTED_MODEL, "HP", "LaserJet Pro M404"))

    private class Offline : CatalogHttp {
        override fun get(url: String, ifNoneMatch: String?, maxBytes: Int): CatalogHttpResult = throw IOException("offline")
    }

    /** HP and Epson are known to the bundled index; only Epson is known to the downloaded one used below. */
    private val bundled = CatalogTestSupport.indexJson(
        Triple("HP", "LaserJet Pro M404", "HP LaserJet Pro M404n"),
        Triple("Epson", "XP-4100 Series", "")
    )

    private fun catalog(bundledText: String?) = OpenPrintingCatalog(
        root = File(tmp.root, "cat"),
        http = Offline(),
        bundledIndexText = { bundledText }
    )

    private fun installIndex(text: String) {
        val live = File(tmp.root, "cat/live")
        live.mkdirs()
        File(live, "index.json").writeText(text)
    }

    @Test fun identityOnlyWhenNothingIsDownloaded() {
        val lk = catalog(bundled).lookup(hp, none)
        assertEquals(CatalogState.IDENTITY_ONLY, lk.state)
        assertEquals("HP", lk.identity?.make)
        assertEquals("LaserJet Pro M404", lk.identity?.model)
        // No shard ships with the bundled index, so there is no profile behind the name.
        assertNull(lk.profile)
        assertFalse(lk.trayMapAllowed)
    }

    @Test fun theBundledIndexNeverSuppliesACapability() {
        val p = CatalogBridgeShapes.payload(catalog(bundled).lookup(hp, none))
        assertEquals("identity_only", p["state"])
        assertEquals(false, p["fromDevice"])
        assertTrue((p["fields"] as List<*>).isEmpty())
        assertNull(p["licenceNote"])
        assertEquals(false, p["trayMapAllowed"])
        val identity = p["identity"] as Map<*, *>
        assertEquals("catalog", identity["origin"])
        assertEquals(false, identity["fromDevice"])
        assertEquals("LaserJet Pro M404", identity["model"])
    }

    @Test fun theDownloadedIndexDecidesEvenWhenItDoesNotKnowTheModel() {
        installIndex(CatalogTestSupport.indexJson(Triple("Epson", "XP-4100 Series", "")))
        val lk = catalog(bundled).lookup(hp, none)
        // The bundled index knows this HP. It is not asked: a downloaded index always decides, and this one says no.
        assertEquals(CatalogState.GENERIC_NO_MATCH, lk.state)
        assertNull(lk.identity)
    }

    @Test fun aDownloadedProfileWinsOverTheBundledIdentity() {
        val files = CatalogTestSupport.sampleFiles()
        installIndex(String(files.getValue("index.json")))
        val shards = File(tmp.root, "cat/live/shards").apply { mkdirs() }
        File(shards, "hp.json").writeText(String(files.getValue("shards/hp.json")))
        val lk = catalog(bundled).lookup(hp, none)
        assertEquals(CatalogState.MODEL_PROFILE, lk.state)
        assertEquals("hp-laserjet-pro-m404", lk.profile?.id)
        // The profile is the whole answer; a bare identity from the bundle is not added on top of it.
        assertNull(lk.identity)
    }

    @Test fun aDownloadedMatchWithNoShardDoesNotFallBackToTheBundledName() {
        installIndex(CatalogTestSupport.indexJson(Triple("HP", "LaserJet Pro M404", "HP LaserJet Pro M404n")))
        val lk = catalog(bundled).lookup(hp, none)
        // Unchanged behaviour: the downloaded index matched, the shard is missing, so nothing is claimed.
        assertEquals(CatalogState.GENERIC_NO_MATCH, lk.state)
        assertNull(lk.identity)
    }

    @Test fun anAmbiguousBundledMatchNamesNothing() {
        val two = CatalogTestSupport.indexJson(
            Triple("Ricoh", "Twin 100", ""),
            Triple("Ricoh", "Twin-100 Series", "")
        )
        val lk = catalog(two).lookup(listOf(CatalogIdentityInput(CatalogTier.DEVICE_REPORTED_MODEL, "Ricoh", "Twin-100")), none)
        assertEquals(CatalogState.GENERIC_AMBIGUOUS, lk.state)
        assertNull(lk.identity)
    }

    @Test fun noBundledIndexAndNothingInstalledIsNoCatalog() {
        assertEquals(CatalogState.GENERIC_NO_CATALOG, catalog(null).lookup(hp, none).state)
    }

    @Test fun anUnreadableBundledIndexIsNoBundle() {
        assertEquals(CatalogState.GENERIC_NO_CATALOG, catalog("not json at all").lookup(hp, none).state)
    }

    @Test fun theBundledAssetHoldsThePublishedIdentities() {
        val asset = listOf(File("src/main/assets/catalog/index.json"), File("app/src/main/assets/catalog/index.json"))
            .firstOrNull { it.isFile }
            ?: throw AssertionError("bundled index asset not found from " + File(".").absolutePath)
        val idx = CatalogIndex.parse(asset.readText()) ?: throw AssertionError("bundled index did not parse")
        assertEquals(6002, idx.entries.size)
        assertEquals(65, idx.entries.map { it.make }.distinct().size)
    }
}
