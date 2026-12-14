package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.26: the margin reaches the IPP engine's job options, and absent stays absent on the way.
 *
 * The Rust wire test (ipp::tests, "a_zero_margin_is_sent_as_a_real_zero") proves what the engine writes
 * into the request: media-col with the four margin members, in hundredths of a millimetre. This test
 * proves the Kotlin half of the same link - that the number the user chose is in the options the engine
 * is handed, that a real zero travels as zero, and that no margin means the key is not there at all.
 * Without both halves the attribute is either never asked for or always asked for.
 */
class Row34_26IppMarginWireTest {

    @Test
    fun `a chosen margin is in the options the engine receives`() {
        val json = RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions(marginMm = 5))
        assertTrue(json.contains("\"marginMm\":5"))
    }

    @Test
    fun `a real zero travels as zero rather than disappearing`() {
        val json = RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions(marginMm = 0))
        assertTrue(json.contains("\"marginMm\":0"))
    }

    @Test
    fun `no margin means the key is absent, not zero`() {
        val json = RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions(marginMm = null))
        assertFalse(json.contains("marginMm"))
    }

    @Test
    fun `the IPP path is offered the margin because it now sends it`() {
        assertEquals(OptionAvailability.AVAILABLE, MarginPolicy.availabilityFor(MarginPath.IPP))
        // And the path still never refuses: a clamped request reports both numbers instead.
        val clamped = MarginPolicy.describe(
            MarginPath.IPP,
            MarginValues.everywhere(listOf(500, 847)),
            requestedHundredths = 200
        )
        assertTrue(clamped.clamped)
        assertEquals(2, clamped.requestedMm)
        assertEquals(5, clamped.appliedMm)
    }
}
