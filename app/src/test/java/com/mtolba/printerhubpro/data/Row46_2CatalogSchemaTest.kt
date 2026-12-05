package com.mtolba.printerhubpro.data

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Spec 46.2, the whole sentence: "قاعدة بيانات مُصدَّرة بنسخة (versioned JSON) مفتاحها الشركة والموديل وDevice ID،
 * وتحتوي لكل موديل: الصورة، ومصدرها، وترخيصها، وتاريخ آخر تحقق، ودرجة الثقة، وخريطة مواضع الخراطيش والأدراج."
 *
 * One test per clause: the version, the key, the six per-model fields, the image provenance rule, and the cartridge and
 * tray position map. Runs under Robolectric because org.json is stubbed on the bare JVM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row46_2CatalogSchemaTest {

    private fun shippedCatalog(): JSONObject {
        val candidates = listOf(
            "src/main/assets/catalog/printer_catalog.json",
            "app/src/main/assets/catalog/printer_catalog.json"
        )
        val file = candidates.map(::File).first { it.exists() }
        return JSONObject(file.readText(Charsets.UTF_8))
    }

    private fun model(
        vendor: String = "HP",
        name: String = "HP LaserJet Pro M404dn",
        deviceId: String? = null,
        image: String? = null,
        imageSource: String? = null,
        imageLicense: String? = null,
        lastVerified: String? = null,
        confidence: String = CatalogSchema.UNVERIFIED,
        hotspots: List<Triple<String, Double, Double>> = emptyList()
    ): JSONObject {
        val visual = JSONObject()
        val arr = JSONArray()
        for ((component, x, y) in hotspots) {
            arr.put(JSONObject().put("component", component).put("label", component).put("dataKey", "comp:$component").put("x", x).put("y", y))
        }
        visual.put("hotspots", arr)
        return JSONObject()
            .put("vendor", vendor)
            .put("canonicalName", name)
            .put("deviceId", deviceId ?: JSONObject.NULL)
            .put("image", image ?: JSONObject.NULL)
            .put("imageSource", imageSource ?: JSONObject.NULL)
            .put("imageLicense", imageLicense ?: JSONObject.NULL)
            .put("lastVerified", lastVerified ?: JSONObject.NULL)
            .put("confidence", confidence)
            .put("visual", visual)
    }

    private fun catalog(version: Int, vararg models: JSONObject): JSONObject {
        val arr = JSONArray()
        models.forEach { arr.put(it) }
        return JSONObject().put("schemaVersion", version).put("models", arr)
    }

    @Test fun theShippedCatalogIsValidUnderTheSchema() {
        val result = CatalogSchema.validate(shippedCatalog())
        assertTrue("problems: ${result.problems}", result.ok)
        assertEquals(emptyList<String>(), result.problems)
        assertEquals(1, shippedCatalog().optInt("schemaVersion", -1))
    }

    @Test fun anUnknownSchemaVersionIsRefusedNotGuessedAt() {
        val future = CatalogSchema.validate(catalog(2, model()))
        assertFalse(future.ok)
        assertTrue(future.problems.any { it.contains("schemaVersion") })

        val missing = CatalogSchema.validate(JSONObject().put("models", JSONArray().put(model())))
        assertFalse("a catalog with no version cannot be read", missing.ok)
        assertTrue(missing.problems.any { it.contains("schemaVersion") })

        assertEquals(setOf(1), CatalogSchema.supportedVersions)
    }

    @Test fun everyModelCarriesTheFieldsTheSentenceNames() {
        assertEquals(
            listOf("vendor", "canonicalName", "deviceId", "image", "imageSource", "imageLicense", "lastVerified", "confidence", "visual"),
            CatalogSchema.requiredModelKeys
        )
        val models = shippedCatalog().getJSONArray("models")
        assertTrue(models.length() > 0)
        for (i in 0 until models.length()) {
            val entry = models.getJSONObject(i)
            for (key in CatalogSchema.requiredModelKeys) {
                assertTrue("${entry.optString("canonicalName")} is missing $key", entry.has(key))
            }
        }
    }

    @Test fun anImageWithoutSourceLicenceAndDateIsRefused() {
        val bare = CatalogSchema.validate(catalog(1, model(image = "hp-m404dn.png", confidence = "high")))
        assertFalse(bare.ok)
        assertTrue(bare.mentions("HP LaserJet Pro M404dn"))
        for (key in listOf("imageSource", "imageLicense", "lastVerified")) {
            assertTrue("$key must be named", bare.problems.any { it.contains(key) })
        }

        val sourced = CatalogSchema.validate(
            catalog(
                1,
                model(
                    image = "hp-m404dn.png",
                    imageSource = "https://example.invalid/hp-m404dn.png",
                    imageLicense = "vendor press kit, editorial use",
                    lastVerified = "2026-12-05",
                    confidence = "high"
                )
            )
        )
        assertTrue("problems: ${sourced.problems}", sourced.ok)
    }

    @Test fun aModelWithNoImageMustSayUnverified() {
        val lying = CatalogSchema.validate(catalog(1, model(image = null, confidence = "high")))
        assertFalse(lying.ok)
        assertTrue(lying.problems.any { it.contains(CatalogSchema.UNVERIFIED) })

        val honest = CatalogSchema.validate(catalog(1, model(image = null, confidence = CatalogSchema.UNVERIFIED)))
        assertTrue("problems: ${honest.problems}", honest.ok)
    }

    @Test fun theKeyIsVendorModelAndDeviceId() {
        assertEquals("hp|hp laserjet pro m404dn|abc123", CatalogSchema.identityKey("HP", "HP LaserJet  Pro M404dn", "ABC123"))
        assertEquals("hp|hp laserjet pro m404dn|", CatalogSchema.identityKey("hp", "hp laserjet pro m404dn", null))
        assertEquals(
            "the same printer written two ways is one key",
            CatalogSchema.identityKey("HP", "HP LaserJet Pro M404dn", null),
            CatalogSchema.identityKey(" hp ", "hp  laserjet pro m404dn", "  ")
        )
    }

    @Test fun lookupPrefersTheDeviceIdEntryAndFallsBackToTheModel() {
        val wide = model(name = "HP LaserJet Pro M404dn", confidence = CatalogSchema.UNVERIFIED)
        val device = model(name = "HP LaserJet Pro M404dn", deviceId = "VNB3K00001", confidence = CatalogSchema.UNVERIFIED)
        val root = catalog(1, wide, device)

        val exact = CatalogSchema.findModel(root, "HP", "HP LaserJet Pro M404dn", "VNB3K00001")
        assertNotNull(exact)
        assertEquals("VNB3K00001", exact!!.optString("deviceId"))

        val unknownDevice = CatalogSchema.findModel(root, "HP", "HP LaserJet Pro M404dn", "SOMETHING-ELSE")
        assertNotNull("an unknown Device ID falls back to the model-wide entry", unknownDevice)
        assertTrue(unknownDevice!!.isNull("deviceId"))

        assertNull("a different model is not a near match", CatalogSchema.findModel(root, "HP", "HP LaserJet Pro M428fdw", null))
        assertNull(CatalogSchema.findModel(root, "Epson", "HP LaserJet Pro M404dn", null))
    }

    @Test fun aCatalogKeyedTwiceOnTheSameIdentityIsRefused() {
        val root = catalog(1, model(), model())
        val result = CatalogSchema.validate(root)
        assertFalse(result.ok)
        assertTrue(result.problems.any { it.contains("duplicate identity key") })
    }

    @Test fun thePositionsMapIsReadPerModelAndAnImpossiblePositionIsRefused() {
        val shipped = shippedCatalog().getJSONArray("models").getJSONObject(0)
        val positions = CatalogSchema.positionsOf(shipped)
        assertTrue("the shipped model records a cartridge position", positions.containsKey("toner"))
        assertTrue("the shipped model records a tray position", positions.containsKey("tray"))
        positions.values.forEach {
            assertTrue("${it.component} x in image", it.x in 0.0..1.0)
            assertTrue("${it.component} y in image", it.y in 0.0..1.0)
        }

        val impossible = CatalogSchema.validate(
            catalog(1, model(hotspots = listOf(Triple("toner", 1.5, 0.5))))
        )
        assertFalse("a position outside the image is not a position", impossible.ok)
        assertTrue(impossible.problems.any { it.contains("outside the image") })
        assertTrue(CatalogSchema.positionsOf(model(hotspots = listOf(Triple("toner", 1.5, 0.5)))).isEmpty())

        assertEquals("no recorded map means not recorded, not no cartridges",
            emptyMap<String, CatalogSchema.Position>(), CatalogSchema.positionsOf(model()))
    }
}
