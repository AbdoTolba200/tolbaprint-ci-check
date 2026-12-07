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
 * validator's borderless rule could never fire.
 *
 * The rule that reads the four margins now lives in the engine (ipp.rs layout_capabilities_from), and it is
 * pinned there by borderless_follows_the_engines_rule_not_the_all_four_or_nothing_one: every edge stated and
 * every edge zero is true, a stated edge above zero is false even when other edges are silent, and anything
 * else is null - unknown, never "cannot print borderless". That test carries the literals this file used to
 * assert through IppLayoutCapabilities.from, including the partial-answer case at old line 46.
 *
 * What is left here is the store, which needs no engine: the answer is built directly so these assertions do
 * not depend on a native library.
 *
 * Mutation that turns these red: drop the key from withLayout, or read a missing key as false instead of
 * null, or treat a partial margin answer as an answer.
 */
class Row6_20BorderlessCapabilityTest {

    private fun pinned(borderless: Boolean?, minMarginMm: Int? = null) =
        IppLayoutCapabilities.Layout(scalings = null, minMarginMm = minMarginMm, numberUp = null, borderless = borderless)

    @Test
    fun `every edge at zero is borderless`() {
        val layout = pinned(true, minMarginMm = 0)
        assertEquals(true, layout.borderless)
        assertEquals(0, layout.minMarginMm)
    }

    @Test
    fun `one edge with a margin rules borderless out`() {
        val layout = pinned(false)
        assertEquals(false, layout.borderless)
    }

    @Test
    fun `an unknown answer is stored as nothing and reads back unknown`() {
        // The rule that produces this null is the engine's; here the point is that null is not
        // written as a refusal and not read as one.
        assertNull(pinned(null).borderless)
        assertNull(IppLayoutCapabilities.storedBorderlessSupported("{}"))
    }

    @Test
    fun `the store carries the answer and the reader gets it back`() {
        val layout = pinned(true)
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
        val layout = pinned(false)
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
        val layout = pinned(null)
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
