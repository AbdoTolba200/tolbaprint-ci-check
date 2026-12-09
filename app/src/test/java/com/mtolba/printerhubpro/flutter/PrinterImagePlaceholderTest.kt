package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.model.PrinterDevice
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
 * 46.1: an image the app cannot vouch for is not shown, and the slot it leaves is an explicit generic
 * placeholder rather than a blank that reads as "still loading".
 *
 * The rule the app depends on: a model photo appears only when the catalog entry carries a named source, a
 * licence, a verification date and a confidence that is not "unverified", and only for the model the screen
 * already names.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrinterImagePlaceholderTest {

    private fun catalog(
        image: String? = "https://example.invalid/m404dn.png",
        imageSource: String? = "vendor media kit",
        imageLicense: String? = "vendor press use",
        lastVerified: String? = "2026-01-15",
        confidence: String? = "verified"
    ): PrinterKnowledgeCatalog {
        val model = JSONObject()
            .put("vendor", "HP")
            .put("canonicalName", "HP LaserJet Pro M404dn")
            .put("aliases", JSONArray().put("hp laserjet pro m404dn").put("m404dn"))
            .put("image", image ?: JSONObject.NULL)
            .put("imageSource", imageSource ?: JSONObject.NULL)
            .put("imageLicense", imageLicense ?: JSONObject.NULL)
            .put("lastVerified", lastVerified ?: JSONObject.NULL)
        if (confidence != null) model.put("confidence", confidence)
        return PrinterKnowledgeCatalog.fromJson(
            JSONObject().put("schemaVersion", 1).put("models", JSONArray().put(model)).toString()
        )
    }

    /**
     * The device's own evidence names the model the catalog does: IPP reports printer-make-and-model as
     * "HP LaserJet Pro M404dn", vendor word included. That matters, because the gate re-derives the match from what
     * the printer reports and never from catalogModelName, which is the row's earlier catalog answer. A fixture whose
     * device evidence said only "LaserJet Pro M404dn" would describe a row the app cannot produce: the same exact
     * matcher that writes catalogModelName would have found nothing to write.
     */
    private fun printer(modelName: String = "HP LaserJet Pro M404dn"): PrinterDevice = PrinterDevice(
        name = "HP LaserJet Pro M404dn",
        ip = "192.168.1.20",
        brandHint = "HP",
        modelHint = "HP LaserJet Pro M404dn",
        catalogModelName = modelName,
        catalogSource = "EXACT_MODEL",
        catalogImageUrl = "https://example.invalid/candidate.png"
    )

    @Test
    fun row46_1_an_entry_with_no_licence_has_no_image_to_show() {
        assertNull(PrinterImagePlaceholder.verifiedCatalogImage(printer(), catalog(imageLicense = null)))
    }

    @Test
    fun row46_1_an_entry_with_no_source_has_no_image_to_show() {
        assertNull(PrinterImagePlaceholder.verifiedCatalogImage(printer(), catalog(imageSource = null)))
    }

    @Test
    fun row46_1_an_entry_with_no_verification_date_has_no_image_to_show() {
        assertNull(PrinterImagePlaceholder.verifiedCatalogImage(printer(), catalog(lastVerified = null)))
    }

    @Test
    fun row46_1_an_unverified_confidence_has_no_image_to_show() {
        assertNull(PrinterImagePlaceholder.verifiedCatalogImage(printer(), catalog(confidence = "unverified")))
    }

    @Test
    fun row46_1_a_fully_sourced_entry_for_the_named_model_yields_its_image() {
        assertEquals(
            "https://example.invalid/m404dn.png",
            PrinterImagePlaceholder.verifiedCatalogImage(printer(), catalog())
        )
    }

    @Test
    fun row46_1_an_image_is_not_borrowed_for_a_model_the_screen_names_differently() {
        // The alias match still finds the entry; the displayed model name is a different machine, so the photo
        // would sit beside the wrong name. That is the fake value the rule exists to stop.
        assertNull(
            PrinterImagePlaceholder.verifiedCatalogImage(printer(modelName = "HP LaserJet Pro M4001dn"), catalog())
        )
    }

    @Test
    fun row46_1_a_stale_catalog_name_does_not_earn_a_photo_the_device_contradicts() {
        // The row the old fuzzy matcher left behind: the HP Smart Tank 7301 carrying the M404dn's catalog name and
        // its EXACT_MODEL label. The device says it is a Smart Tank, so the gate must not put an M404dn photo beside
        // that name. This is why the gate re-derives the match instead of trusting catalogModelName.
        val smartTank = PrinterDevice(
            name = "HP Smart Tank 7301",
            ip = "10.44.0.7",
            brandHint = "HP",
            modelHint = "HP Smart Tank 7301",
            catalogModelName = "HP LaserJet Pro M404dn",
            catalogSource = "EXACT_MODEL",
            catalogImageUrl = ""
        )
        assertNull(PrinterImagePlaceholder.verifiedCatalogImage(smartTank, catalog()))
    }

    @Test
    fun row46_1_a_printer_with_no_catalog_model_name_shows_no_catalog_image() {
        assertNull(PrinterImagePlaceholder.verifiedCatalogImage(printer(modelName = ""), catalog()))
    }

    @Test
    fun row46_1_the_device_icon_and_the_users_own_photo_are_shown() {
        assertTrue(PrinterImagePlaceholder.mayShow("device", "/data/printer_images/a.png", catalogVouches = false))
        assertTrue(PrinterImagePlaceholder.mayShow("user", "/data/printer_images/b.img", catalogVouches = false))
    }

    @Test
    fun row46_1_a_catalog_photo_shows_only_when_the_catalog_vouches_for_it() {
        assertFalse(PrinterImagePlaceholder.mayShow("official", "/data/printer_images/c.png", catalogVouches = false))
        assertTrue(PrinterImagePlaceholder.mayShow("official", "/data/printer_images/c.png", catalogVouches = true))
        assertFalse(PrinterImagePlaceholder.mayShow("representative", "/data/printer_images/d.png", catalogVouches = true))
        assertFalse(PrinterImagePlaceholder.mayShow("trusted", "/data/printer_images/e.png", catalogVouches = true))
        assertFalse(PrinterImagePlaceholder.mayShow("none", null, catalogVouches = true))
    }

    @Test
    fun row46_1_a_source_with_no_local_file_shows_nothing() {
        assertFalse(PrinterImagePlaceholder.mayShow("user", null, catalogVouches = false))
        assertFalse(PrinterImagePlaceholder.mayShow("device", "", catalogVouches = false))
    }

    @Test
    fun row46_1_the_empty_slot_is_a_named_placeholder_not_a_blank() {
        // 46.4: there is no single placeholder id any more. Each absence has its own id, so this asserts the one
        // the default state carries and the shape of the slot, which is what 46.1 was pinning.
        val state = PrinterImagePlaceholder.Absence.NO_MODEL_REPORTED
        val slot = PrinterImagePlaceholder.slot(showImage = false, absence = state)
        assertEquals(false, slot["showImage"])
        assertEquals(state.id, slot["placeholder"])
        assertEquals("generic", slot["placeholderKind"])
        assertNotNull(slot["placeholderLabelAr"])
        assertNotNull(slot["placeholderLabelEn"])
        val id = slot["placeholder"].toString()
        assertTrue("the id names the state: $id", id == "no_model_reported")
        val labels = listOf(slot["placeholderLabelAr"], slot["placeholderLabelEn"]).joinToString(" ")
        for (brand in listOf("hp", "canon", "epson", "brother", "samsung", "xerox", "lexmark")) {
            assertFalse("the placeholder names no vendor: $labels", labels.lowercase().contains(brand))
        }
    }

    @Test
    fun row46_1_a_shown_image_clears_the_placeholder_keys() {
        val slot = PrinterImagePlaceholder.slot(showImage = true)
        assertEquals(true, slot["showImage"])
        assertNull(slot["placeholder"])
        assertNull(slot["placeholderKind"])
        assertNull(slot["placeholderLabelAr"])
        assertNull(slot["placeholderLabelEn"])
    }
}
