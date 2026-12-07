package com.mtolba.printerhubpro.printing

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 6.20: borderless reaches the store.
 *
 * The core computes borderless_supported from the four margins (ipp_extractor.rs:596) and emits it (:614),
 * and until now the Kotlin store dropped it, so borderlessSupported was null in production and the
 * validator's borderless rule could never fire. The rule here is the engine's, applied to the same four
 * attributes: every edge reported and every edge zero is true, every edge reported with one non-zero edge
 * is false, and a printer that answered partly is null - unknown, never "cannot print borderless".
 *
 * Mutation that turns these red: drop the key from withLayout, or read a missing key as false instead of
 * null, or treat a partial margin answer as an answer.
 */
class Row6_20BorderlessCapabilityTest {

    private fun margins(bottom: String?, left: String?, right: String?, top: String?) =
        listOfNotNull(
            bottom?.let { "media-bottom-margin-supported" to it },
            left?.let { "media-left-margin-supported" to it },
            right?.let { "media-right-margin-supported" to it },
            top?.let { "media-top-margin-supported" to it }
        )

    @Test
    fun `every edge at zero is borderless`() {
        val layout = IppLayoutCapabilities.from(margins("0", "0", "0", "0"))
        assertEquals(true, layout.borderless)
        assertEquals(0, layout.minMarginMm)
    }

    @Test
    fun `one edge with a margin rules borderless out`() {
        val layout = IppLayoutCapabilities.from(margins("0", "0", "0", "500"))
        assertEquals(false, layout.borderless)
    }

    @Test
    fun `a partial margin answer is unknown, not an answer`() {
        assertNull(IppLayoutCapabilities.from(margins("0", "0", "0", null)).borderless)
        assertNull(IppLayoutCapabilities.from(emptyList()).borderless)
    }

    @Test
    fun `the store carries the answer and the reader gets it back`() {
        val layout = IppLayoutCapabilities.from(margins("0", "0", "0", "0"))
        val blob = IppLayoutCapabilities.withLayout(
            existing = "",
            layout = layout,
            rawScalingKeywords = null,
            rawMediaKeywords = null,
            verifiedAt = 1L
        )
        assertTrue(blob != null)
        assertEquals(true, JSONObject(blob!!).getBoolean("ippBorderlessSupported"))
        assertEquals(true, IppLayoutCapabilities.storedBorderlessSupported(blob))
    }

    @Test
    fun `a refused borderless is stored as false, not as absence`() {
        val layout = IppLayoutCapabilities.from(margins("100", "100", "100", "100"))
        val blob = IppLayoutCapabilities.withLayout(
            existing = "",
            layout = layout,
            rawScalingKeywords = null,
            rawMediaKeywords = null,
            verifiedAt = 1L
        )
        assertEquals(false, JSONObject(blob!!).getBoolean("ippBorderlessSupported"))
        assertEquals(false, IppLayoutCapabilities.storedBorderlessSupported(blob))
    }

    @Test
    fun `a printer that said nothing writes nothing`() {
        val layout = IppLayoutCapabilities.from(emptyList())
        assertNull(
            IppLayoutCapabilities.withLayout(
                existing = """{"ippMinMarginMm":5}""",
                layout = layout,
                rawScalingKeywords = null,
                rawMediaKeywords = null,
                verifiedAt = 1L
            )
        )
        // And an older record that never stored the key stays unknown rather than becoming a refusal.
        assertNull(IppLayoutCapabilities.storedBorderlessSupported("""{"ippMinMarginMm":5}"""))
    }
}
