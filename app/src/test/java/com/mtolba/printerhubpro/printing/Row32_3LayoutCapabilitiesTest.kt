package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Row 32.3 capability half: scaling and margins from what the printer reported only. org.json needs Robolectric. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
@RunWith(RobolectricTestRunner::class)
class Row32_3LayoutCapabilitiesTest {
    private fun a(vararg p: Pair<String, String>) = p.toList()

    // The scaling and margin tables this file used to assert are now pinned in the engine
    // (native/printer_core/src/ipp.rs) with the same literals, because the rule moved there:
    //   nothingReportedMeansNothingStored          -> the_layout_scalings_are_the_printers_keywords_in_the_engines_names
    //                                                 and a_margin_needs_every_side_before_it_is_a_margin
    //   scalingNamesMapAndUnmappableOnesAreDropped -> the_layout_scalings_are_the_printers_keywords_in_the_engines_names
    //   customIsNeverInvented                      -> the same test (asserts "custom" is absent)
    //   minimumMarginIsTheStrictestSideRoundedUp   -> the_smallest_margin_is_the_strictest_side_rounded_up
    //   aPartialMarginAnswerIsNotReported          -> a_margin_needs_every_side_before_it_is_a_margin
    // What is left here needs no engine: the stored record, and the fact that a read without an
    // engine refuses to answer.
    @Test fun aReadWithoutTheEngineThrowsInsteadOfAnswering() {
        // Catches a bridge that answers an empty layout when the engine is missing: the printer would
        // then look like it reported no scaling and no margin, which is a fact about nothing.
        try {
            IppLayoutCapabilities.from(a("print-scaling-supported" to "fit"))
            org.junit.Assert.fail("expected DiscoveryChannelUnavailable")
        } catch (expected: com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable) {
            // the read refused to answer, which is the point
        }
    }

    @Test fun storedValuesReadBackAndAbsenceStaysNull() {
        assertEquals(setOf("fit", "actual"), IppLayoutCapabilities.storedScalings("{\"ippScalingsSupported\":[\"fit\",\"actual\"]}"))
        assertEquals(4, IppLayoutCapabilities.storedMinMarginMm("{\"ippMinMarginMm\":4}"))
        assertNull(IppLayoutCapabilities.storedScalings("{}")); assertNull(IppLayoutCapabilities.storedScalings(""))
        assertNull(IppLayoutCapabilities.storedMinMarginMm("{}")); assertNull(IppLayoutCapabilities.storedMinMarginMm("not json"))
        assertNull(IppLayoutCapabilities.storedScalings("{\"ippScalingsSupported\":[]}"))
    }
}
