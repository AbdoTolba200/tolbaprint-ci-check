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
    private fun m(b: String, l: String, r: String, t: String) = a(
        "media-bottom-margin-supported" to b, "media-left-margin-supported" to l,
        "media-right-margin-supported" to r, "media-top-margin-supported" to t
    )

    @Test fun nothingReportedMeansNothingStored() {
        val l = IppLayoutCapabilities.from(emptyList())
        assertNull(l.scalings); assertNull(l.minMarginMm)
    }

    @Test fun scalingNamesMapAndUnmappableOnesAreDropped() {
        // fill is a name the engine has (spec 8.21), so it survives beside fit and none. The order is the
        // printer's own keyword order, which is why fill comes after actual here. "auto" still has no name
        // and is still dropped, which is what this case is for, so the last line keeps it on its own.
        assertEquals(listOf("fit", "actual", "fill"), IppLayoutCapabilities.from(a("print-scaling-supported" to "auto,fit,none,fill")).scalings)
        assertEquals(listOf("fit"), IppLayoutCapabilities.from(a("print-scaling-supported" to "auto-fit")).scalings)
        assertEquals(listOf("fill"), IppLayoutCapabilities.from(a("print-scaling-supported" to "auto,fill")).scalings)
        assertNull(IppLayoutCapabilities.from(a("print-scaling-supported" to "auto")).scalings)
    }

    @Test fun customIsNeverInvented() {
        assertEquals(false, IppLayoutCapabilities.from(a("print-scaling-supported" to "fit,none")).scalings!!.contains("custom"))
    }

    @Test fun minimumMarginIsTheStrictestSideRoundedUp() {
        assertEquals(0, IppLayoutCapabilities.from(m("0", "0", "0", "0")).minMarginMm)
        assertEquals(1, IppLayoutCapabilities.from(m("50", "100", "100", "100")).minMarginMm)
        assertEquals(5, IppLayoutCapabilities.from(m("423", "100", "100", "100")).minMarginMm)
        assertEquals(5, IppLayoutCapabilities.from(m("423,1000", "423", "500", "317")).minMarginMm)
    }

    @Test fun aPartialMarginAnswerIsNotReported() {
        assertNull(IppLayoutCapabilities.from(a("media-bottom-margin-supported" to "0", "media-left-margin-supported" to "0")).minMarginMm)
    }

    @Test fun storedValuesReadBackAndAbsenceStaysNull() {
        assertEquals(setOf("fit", "actual"), IppLayoutCapabilities.storedScalings("{\"ippScalingsSupported\":[\"fit\",\"actual\"]}"))
        assertEquals(4, IppLayoutCapabilities.storedMinMarginMm("{\"ippMinMarginMm\":4}"))
        assertNull(IppLayoutCapabilities.storedScalings("{}")); assertNull(IppLayoutCapabilities.storedScalings(""))
        assertNull(IppLayoutCapabilities.storedMinMarginMm("{}")); assertNull(IppLayoutCapabilities.storedMinMarginMm("not json"))
        assertNull(IppLayoutCapabilities.storedScalings("{\"ippScalingsSupported\":[]}"))
    }
}
