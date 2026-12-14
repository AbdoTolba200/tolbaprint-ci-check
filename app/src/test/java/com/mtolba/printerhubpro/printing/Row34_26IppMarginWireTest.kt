package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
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
    /** Resets the engine's rule before and after every test, so a lost finally cannot leak a stub. */
    @get:Rule
    val marginRule = MarginRuleStub()


    @Test
    fun `a chosen margin is in the options the engine receives`() {
        val json = RustNetBridge.ippJobOptionsJson(
            RustNetBridge.IppJobOptions(marginTop = 500, marginBottom = 500, marginLeft = 500, marginRight = 500)
        )
        // 34.26: the four media-col members, in hundredths, and the removed key not present at all.
        for (edge in listOf("marginTop", "marginBottom", "marginLeft", "marginRight")) {
            assertTrue("$edge must carry 500: $json", json.contains("\"$edge\":500"))
        }
        assertFalse("marginMm must not travel", json.contains("marginMm"))
    }

    @Test
    fun `a real zero travels as zero rather than disappearing`() {
        val json = RustNetBridge.ippJobOptionsJson(
            RustNetBridge.IppJobOptions(marginTop = 0, marginBottom = 0, marginLeft = 0, marginRight = 0)
        )
        assertTrue("a zero margin is a real request: $json", json.contains("\"marginTop\":0"))
    }

    @Test
    fun `no margin means the key is absent, not zero`() {
        val json = RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions())
        assertFalse(json.contains("marginTop"))
        assertFalse(json.contains("mediaWidthMm"))
    }

    @Test
    fun `the IPP path is offered the margin because it now sends it`() {
        assertEquals(OptionAvailability.AVAILABLE, MarginPolicy.availabilityFor(MarginPath.IPP))
        // And the path still never refuses: a clamped request reports both numbers instead. The rule
        // itself is the engine's, so this says what the engine answered for a 2 mm request against a
        // printer advertising 5 mm and 8.47 mm.
        marginRule.answer(MarginRuleStub.movedTo(sent = 500, requested = 200))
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
