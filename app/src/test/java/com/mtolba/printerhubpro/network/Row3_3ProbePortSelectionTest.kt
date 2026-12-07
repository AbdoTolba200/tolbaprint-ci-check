package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 3.3, the port-selection items only: standard (631, 9100, 515), additional (8631, 10631) and configured
 * (2525, 1234) ports are probed; 80/443 are web ports and never chosen as a print-protocol probe; an open port alone
 * adds nothing that is not a known or configured print port; the count is capped. NOT covered by this file: that the
 * probe is read-only and withholds IPP until HTTP is proven (adaptive probe, Rust), IPPS 443 handling, and any
 * real printer. So 3.3 stays partial. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row3_3ProbePortSelectionTest {
    private fun pick(open: List<Int>, hint: Int = 0) = PrinterNetworkTools.protocolProbeCandidates(open, hint)

    @Test fun standardPrintPortsAreProbed() = assertEquals(setOf(631, 9100, 515), pick(listOf(631, 9100, 515)).toSet())

    @Test fun additionalIppPortsAreProbed() {
        val r = pick(listOf(8631, 10631)); assertEquals(setOf(8631, 10631), r.toSet())
    }

    @Test fun aConfiguredPortComesFirstEvenWhenNonStandard() {
        assertEquals(listOf(2525, 631), pick(listOf(631, 2525), hint = 2525))
        assertEquals(listOf(1234), pick(listOf(1234), hint = 1234))
    }

    @Test fun anUnknownOpenPortWithNoHintIsNotProbed() = assertTrue(pick(listOf(2525, 1234, 7777)).isEmpty())

    @Test fun webPortsAreNeverPickedAsAPrintProbeEvenWhenHinted() {
        assertFalse(80 in pick(listOf(80, 631), hint = 80)); assertFalse(443 in pick(listOf(443, 9100), hint = 443))
        assertTrue(pick(listOf(80, 443)).isEmpty())
    }

    @Test fun noMoreThanFourPortsPerHostAndNoDuplicates() {
        val r = pick(listOf(631, 9100, 9101, 9102, 9103, 515, 8631, 631), hint = 9100)
        assertEquals(PrinterNetworkTools.MAX_PROTOCOL_PROBE_PORTS, r.size); assertEquals(r.distinct(), r); assertEquals(9100, r.first())
    }
}
