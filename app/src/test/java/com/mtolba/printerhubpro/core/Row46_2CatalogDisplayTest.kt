package com.mtolba.printerhubpro.core

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Spec 46.2 carried into the app: the catalog's per-model image and its provenance are read, and an image the file
 * cannot vouch for is never handed to the UI.
 *
 * The rule the app depends on: an image is shown only when it has a source, a licence, a verification date and a
 * confidence that is not "unverified". Anything less shows nothing, because a model photo with no provenance reads as
 * fact to whoever sees it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row46_2CatalogDisplayTest {

    private fun catalogJson(
        deviceId: Any? = null,
        image: Any? = null,
        imageSource: Any? = null,
        imageLicense: Any? = null,
        lastVerified: Any? = null,
        confidence: String? = "unverified"
    ): String {
        val model = JSONObject()
            .put("vendor", "HP")
            .put("canonicalName", "HP LaserJet Pro M404dn")
            .put("aliases", JSONArray().put("hp m404dn"))
            .put("deviceId", deviceId ?: JSONObject.NULL)
            .put("image", image ?: JSONObject.NULL)
            .put("imageSource", imageSource ?: JSONObject.NULL)
            .put("imageLicense", imageLicense ?: JSONObject.NULL)
            .put("lastVerified", lastVerified ?: JSONObject.NULL)
        if (confidence != null) model.put("confidence", confidence)
        return JSONObject().put("schemaVersion", 1).put("models", JSONArray().put(model)).toString()
    }

    private fun onlyModel(json: String): PrinterKnowledgeCatalog.ModelEntry =
        PrinterKnowledgeCatalog.fromJson(json).allModels().single()

    private fun vouched(
        image: String = "hp-m404dn.png",
        imageSource: String? = "https://example.invalid/hp-m404dn.png",
        imageLicense: String? = "vendor press kit, editorial use",
        lastVerified: String? = "2026-12-05",
        confidence: String = "high"
    ): PrinterKnowledgeCatalog.ModelEntry =
        onlyModel(
            catalogJson(
                image = image,
                imageSource = imageSource,
                imageLicense = imageLicense,
                lastVerified = lastVerified,
                confidence = confidence
            )
        )

    @Test fun theLoaderReadsTheImageProvenanceInsteadOfDroppingIt() {
        val entry = onlyModel(
            catalogJson(
                deviceId = "VNB3K00001",
                image = "hp-m404dn.png",
                imageSource = "https://example.invalid/hp-m404dn.png",
                imageLicense = "vendor press kit, editorial use",
                lastVerified = "2026-12-05",
                confidence = "high"
            )
        )
        assertEquals("VNB3K00001", entry.deviceId)
        assertEquals("hp-m404dn.png", entry.image)
        assertEquals("https://example.invalid/hp-m404dn.png", entry.imageSource)
        assertEquals("vendor press kit, editorial use", entry.imageLicense)
        assertEquals("2026-12-05", entry.lastVerified)
        assertEquals("high", entry.confidence)
    }

    @Test fun anImageWithSourceLicenceDateAndConfidenceIsShown() {
        assertEquals("hp-m404dn.png", vouched().displayableImage)
    }

    @Test fun anImageMissingAnyProvenanceIsNotShown() {
        assertNull("no licence", vouched(imageLicense = null).displayableImage)
        assertNull("no source", vouched(imageSource = null).displayableImage)
        assertNull("no verification date", vouched(lastVerified = null).displayableImage)
        assertNull("blank licence", vouched(imageLicense = "   ").displayableImage)
    }

    @Test fun anUnverifiedImageIsNotShown() {
        assertNull(vouched(confidence = "unverified").displayableImage)
        assertNull(vouched(confidence = "UNVERIFIED").displayableImage)
    }

    @Test fun aModelWithNoImageShowsNothing() {
        assertNull(onlyModel(catalogJson()).displayableImage)
    }

    @Test fun absentFieldsReadAsNullAndTheDefaultConfidenceIsUnverified() {
        val entry = onlyModel(catalogJson(confidence = null))
        assertNull("no Device ID recorded", entry.deviceId)
        assertNull(entry.image)
        assertEquals("unverified", entry.confidence)
        assertNull(entry.displayableImage)
    }

    private fun shippedModels(): List<PrinterKnowledgeCatalog.ModelEntry> {
        val candidates = listOf(
            "src/main/assets/catalog/printer_catalog.json",
            "app/src/main/assets/catalog/printer_catalog.json"
        )
        val file = candidates.map(::File).first { it.exists() }
        return PrinterKnowledgeCatalog.fromJson(file.readText(Charsets.UTF_8)).allModels()
    }

    /**
     * The invariant, not the inventory.
     *
     * This test used to assert that no shipped model carried a vouched-for image, which was true while 46.1 had no
     * sourcing route and stopped being true the moment one arrived. A rule that forbids data stops being a rule as
     * soon as the work succeeds, and the fix for that is not to delete the test but to assert what it was standing
     * in for: whatever ships, an image reaches the screen only with its provenance complete. It passes on an empty
     * set, which is what makes it survive the sourcing question in either direction.
     */
    @Test fun everyShippedImageEitherCarriesItsFullProvenanceOrIsNotShown() {
        val models = shippedModels()
        assertTrue("the shipped catalog has models", models.isNotEmpty())

        for (entry in models) {
            val shown = entry.displayableImage
            if (shown != null) {
                assertTrue("${entry.canonicalName} shows an image with no source", !entry.imageSource.isNullOrBlank())
                assertTrue("${entry.canonicalName} shows an image with no licence", !entry.imageLicense.isNullOrBlank())
                assertTrue("${entry.canonicalName} shows an image with no checked-at date", !entry.lastVerified.isNullOrBlank())
                assertTrue(
                    "${entry.canonicalName} shows an image marked ${entry.confidence}",
                    !entry.confidence.equals("unverified", ignoreCase = true)
                )
            }
            // The other half: an entry that carries an image but not its provenance must show nothing, rather than
            // handing the frame a picture it cannot attribute.
            if (!entry.image.isNullOrBlank() && shown == null) {
                assertTrue(
                    "${entry.canonicalName} has an image and incomplete provenance but claims one",
                    entry.imageSource.isNullOrBlank() ||
                        entry.imageLicense.isNullOrBlank() ||
                        entry.lastVerified.isNullOrBlank() ||
                        entry.confidence.equals("unverified", ignoreCase = true)
                )
            }
        }
    }

    @Test fun anEntryWithAnImageAndABlankLicenceIsNotShown() {
        assertNull(vouched(imageLicense = "   ").displayableImage)
    }

    @Test fun anEntryWithALicenceAndNoSourceIsNotShown() {
        assertNull(vouched(imageSource = null).displayableImage)
    }

    @Test fun anEmptyCatalogPassesAndEveryPrinterFallsToThePlaceholder() {
        val empty = PrinterKnowledgeCatalog.fromJson("""{"schemaVersion":1,"models":[]}""")
        assertEquals(emptyList<PrinterKnowledgeCatalog.ModelEntry>(), empty.allModels())
        val slot = com.mtolba.printerhubpro.flutter.PrinterImagePlaceholder.slot(
            showImage = false,
            absence = com.mtolba.printerhubpro.flutter.PrinterImagePlaceholder.Absence.NO_PHOTO_IN_CATALOG
        )
        assertEquals(false, slot["showImage"])
        assertEquals("no_photo_in_catalog", slot["placeholder"])
    }
}
