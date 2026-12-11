package com.mtolba.printerhubpro.nativecore

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.26, restated for the live road: quality reaches the printer as the IPP print-quality enum, and nothing
 * sends a resolution.
 *
 * The row used to be pinned by Row34_26DispatcherAttributesTest, which asserted AndroidPrintDispatcher's
 * quality-to-dpi table: DRAFT 300, NORMAL 600, HIGH 1200, and no resolution for an unmapped quality. That table
 * lived on the framework print path and left the tree with it. The row's subject did not: what a person picks
 * still has to reach the printer, and on the live road it reaches it as an attribute number, not as a dpi.
 *
 * The chain has two halves and this file is one of them.
 *  - Rust decides the number: `plan_quality_number` in ipp.rs maps DRAFT/NORMAL/HIGH to 3/4/5 and everything
 *    else to 0, and the encoder writes print-quality only inside 3..=5 (ipp.rs:3125-3127). That half is pinned
 *    by `plan_quality_number_is_the_rfc_enum_and_zero_outside_it` and by the byte-level encoder test that
 *    expects enum 5 for high (ipp.rs, the Print-Job request test).
 *  - Kotlin carries it: the plan's number goes into the IPP job options JSON, and no attribute that names a
 *    resolution is ever built here.
 *
 * What this test proves is the second half, which is the half a JVM can see: the number travels under the name
 * the encoder reads, and the options carry no resolution key at all. What it does not prove: that a printer
 * honours the enum, and that a device run's plan reports the number it should - both are device facts.
 *
 * The mutation that must make the first test red: dropping printQuality from ippJobOptionsJson, which would send
 * no quality at all and leave the printer on its own default. The mutation for the second: adding a
 * printer-resolution attribute.
 */
class IppQualityReachesTheWireTest {

    private fun options(printQuality: Int) = RustNetBridge.IppJobOptions(
        media = "iso_a4_210x297mm",
        printQuality = printQuality,
    )

    @Test
    fun `the plan's print-quality number travels under the name the encoder reads`() {
        listOf(3, 4, 5).forEach { number ->
            val json = JSONObject(RustNetBridge.ippJobOptionsJson(options(number)))
            assertTrue("printQuality is missing from the job options", json.has("printQuality"))
            assertEquals(number, json.getInt("printQuality"))
        }
        // -1 is the "nobody chose" default the options type carries: it travels as it is and the encoder's
        // 3..=5 guard drops it, which is the behaviour the row claims for an unmapped quality.
        assertEquals(-1, JSONObject(RustNetBridge.ippJobOptionsJson(options(-1))).getInt("printQuality"))
    }

    @Test
    fun `no attribute that names a resolution is ever built`() {
        val json = JSONObject(
            RustNetBridge.ippJobOptionsJson(
                RustNetBridge.IppJobOptions(
                    media = "iso_a4_210x297mm",
                    printColorMode = "monochrome",
                    printQuality = 5,
                    printScaling = "fit",
                )
            )
        )
        val keys = json.keys().asSequence().toList()
        val resolutionKeys = keys.filter { key ->
            val lower = key.lowercase()
            lower.contains("resolution") || lower.contains("dpi")
        }
        assertTrue(
            "the job options carry a resolution attribute: $resolutionKeys. Quality reaches the printer as " +
                "print-quality (3/4/5) and nothing sends a resolution.",
            resolutionKeys.isEmpty()
        )
        // The keys the encoder reads, so a rename cannot quietly drop one of them from this check.
        listOf("media", "mediaSource", "sides", "printColorMode", "printQuality", "printScaling").forEach {
            assertTrue("the options no longer carry $it", keys.contains(it))
        }
        assertFalse(
            "a resolution number reached the options under another name",
            keys.any { it.lowercase().contains("ppi") }
        )
    }
}
