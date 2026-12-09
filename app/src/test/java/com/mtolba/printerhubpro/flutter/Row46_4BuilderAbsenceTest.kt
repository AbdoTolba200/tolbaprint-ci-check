package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment

/**
 * The absence state the frame receives, read off the builder's own output rather than off the placeholder object, so
 * the test covers the wiring and not just the vocabulary.
 *
 * No network is touched: the device icon list is empty and no catalogue entry carries provenance, so every path here
 * ends at a slot without a socket.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row46_4BuilderAbsenceTest {

    private val catalog = ModelProfilesCatalog.fromJson("{}")

    private fun profile(printer: PrinterDevice): Map<String, Any?> {
        val built = PrinterVisualProfileBuilder.build(
            context = RuntimeEnvironment.getApplication(),
            printer = printer,
            knowledgeCatalog = null,
            profilesCatalog = catalog,
            deviceIconCandidates = emptyList()
        )
        assertEquals(true, built["ok"])
        @Suppress("UNCHECKED_CAST")
        return built["image"] as Map<String, Any?>
    }

    private fun device(
        id: String,
        modelHint: String,
        catalogImageUrl: String = ""
    ) = PrinterDevice(
        id = id,
        name = modelHint,
        ip = "192.168.1.20",
        brandHint = "",
        modelHint = modelHint,
        catalogModelName = modelHint,
        catalogSource = "NONE",
        catalogImageUrl = catalogImageUrl
    )

    @Test
    fun row46_4_a_device_that_reports_no_model_says_so_and_does_not_claim_an_empty_catalogue() {
        val image = profile(device("no-model", "Generic Network Printer"))
        assertEquals(false, image["showImage"])
        assertEquals("no_model_reported", image["placeholder"])
        assertNull(image["localPath"])
        assertNull(image["remoteUrl"])
        @Suppress("UNCHECKED_CAST")
        val evidence = image["evidence"] as Map<String, Any?>
        assertEquals(emptyList<String>(), evidence["askedCodes"])
    }

    @Test
    fun row46_4_a_device_with_a_model_and_no_answer_says_the_catalogue_has_none() {
        val image = profile(device("m404-1", "HP LaserJet Enterprise M404dn"))
        assertEquals(false, image["showImage"])
        assertEquals("no_photo_in_catalog", image["placeholder"])
        @Suppress("UNCHECKED_CAST")
        val evidence = image["evidence"] as Map<String, Any?>
        assertEquals(listOf("M404dn"), evidence["askedCodes"])
    }

    @Test
    fun row46_4_the_second_look_on_the_same_screen_says_it_did_not_check_rather_than_nothing_exists() {
        val printer = device("m404-2", "HP LaserJet Enterprise M404dn")
        assertEquals("no_photo_in_catalog", profile(printer)["placeholder"])
        // The chain rests after an automatic miss, so the next look did not happen - and says so.
        assertEquals("lookup_incomplete", profile(printer)["placeholder"])
    }

    @Test
    fun row46_4_a_candidate_url_the_catalogue_cannot_vouch_for_is_a_photo_we_may_not_show() {
        val image = profile(
            device("m404-3", "HP LaserJet Enterprise M404dn", catalogImageUrl = "https://example.invalid/m404dn.png")
        )
        assertEquals(false, image["showImage"])
        assertEquals("photo_not_licensed", image["placeholder"])
        // The URL does not travel: a client that ignores showImage must have nothing to render.
        assertNull(image["remoteUrl"])
        assertNull(image["localPath"])
    }

    @Test
    fun row46_4_no_photo_ever_arrives_labelled_official() {
        val image = profile(
            device("m404-4", "HP LaserJet Enterprise M404dn", catalogImageUrl = "https://example.invalid/m404dn.png")
        )
        assertEquals("none", image["source"])
        assertEquals(false, image["isVerifiedModel"])
    }
}
