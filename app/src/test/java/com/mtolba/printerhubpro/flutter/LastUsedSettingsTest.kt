package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). Covers the mapper only, not the handler or the repo query. */
class LastUsedSettingsTest {
    private fun s(confirmed: Boolean, quality: String? = null, source: String? = null) = LastUsedSettings(
        printerId = "p1", documentKind = "pdf", confirmed = confirmed, completedAtMs = 5L, copies = 2,
        colorMode = "MONO", duplex = null, paperSize = "A4", quality = quality, orientation = null,
        margins = null, paperSource = source, pageRange = "All", mediaType = null
    )

    @Test fun `an accepted but unconfirmed job is not offered as a last success`() {
        assertNull(s(confirmed = false).toBridgeMap())
    }

    @Test fun `unrecorded settings stay null and are not replaced by defaults`() {
        val m = s(confirmed = true).toBridgeMap()!!
        @Suppress("UNCHECKED_CAST") val settings = m["settings"] as Map<String, Any?>
        assertEquals(true, m["success"])
        listOf("duplex", "quality", "orientation", "margins", "paperSource", "mediaType").forEach {
            assertTrue("$it must be present and null", settings.containsKey(it) && settings[it] == null)
        }
        assertEquals("A4", settings["paperSize"])
        assertEquals(2, settings["copies"])
    }

    @Test fun `recorded quality and source pass through unchanged`() {
        @Suppress("UNCHECKED_CAST")
        val settings = s(true, "high", "tray2").toBridgeMap()!!["settings"] as Map<String, Any?>
        assertEquals("high", settings["quality"])
        assertEquals("tray2", settings["paperSource"])
    }
}
