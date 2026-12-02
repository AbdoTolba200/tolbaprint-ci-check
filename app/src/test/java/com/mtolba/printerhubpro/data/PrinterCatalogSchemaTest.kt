package com.mtolba.printerhubpro.data

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Spec §46 (rows 46.1-46.2): the catalog carries a version and, per model, the fields
 * the spec asks for about its image: source, license, last verified, confidence.
 *
 * A null image with confidence "unverified" is a true statement. A populated image
 * with no source, license or verification date is not, so it is rejected here.
 * Runs under Robolectric because org.json is stubbed on the bare JVM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrinterCatalogSchemaTest {

    private fun catalog(): JSONObject {
        val candidates = listOf(
            "src/main/assets/catalog/printer_catalog.json",
            "app/src/main/assets/catalog/printer_catalog.json"
        )
        val file = candidates.map(::File).first { it.exists() }
        return JSONObject(file.readText(Charsets.UTF_8))
    }

    @Test
    fun `catalog declares a schema version`() {
        assertEquals(1, catalog().optInt("schemaVersion", -1))
    }

    @Test
    fun `every model carries the image provenance keys`() {
        val models = catalog().getJSONArray("models")
        assertTrue(models.length() > 0)
        val required = listOf("deviceId", "image", "imageSource", "imageLicense", "lastVerified", "confidence")
        for (i in 0 until models.length()) {
            val model = models.getJSONObject(i)
            for (key in required) {
                assertTrue("${model.optString("canonicalName")} is missing $key", model.has(key))
            }
        }
    }

    @Test
    fun `a model with no image says unverified instead of guessing`() {
        val models = catalog().getJSONArray("models")
        for (i in 0 until models.length()) {
            val model = models.getJSONObject(i)
            if (model.isNull("image")) {
                assertEquals(
                    "${model.optString("canonicalName")}: no image means unverified",
                    "unverified",
                    model.optString("confidence")
                )
            }
        }
    }

    @Test
    fun `a populated image must name its source license and verification date`() {
        val models = catalog().getJSONArray("models")
        for (i in 0 until models.length()) {
            val model = models.getJSONObject(i)
            if (!model.isNull("image")) {
                val name = model.optString("canonicalName")
                assertFalse("$name: image without source", model.isNull("imageSource"))
                assertFalse("$name: image without license", model.isNull("imageLicense"))
                assertFalse("$name: image without lastVerified", model.isNull("lastVerified"))
            }
        }
    }
}
