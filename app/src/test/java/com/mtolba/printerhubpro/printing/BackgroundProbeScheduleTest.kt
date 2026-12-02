package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterOnlineState
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The live monitor depends on these numbers. The reference below is the original rule from
 * PrinterRepository.shouldProbePrinterInBackground, copied by hand before it was moved: the new code must
 * answer the same for every combination of its inputs.
 */
class BackgroundProbeScheduleTest {
    private fun legacyDue(age: Long, port: Int, state: PrinterOnlineState, pingOk: Boolean): Boolean = when {
        port in setOf(8631, 10631, 18631) -> age >= 8_000L
        state == PrinterOnlineState.UNKNOWN -> age >= 8_000L
        state == PrinterOnlineState.DEGRADED || state == PrinterOnlineState.BUSY -> age >= 10_000L
        pingOk.not() -> age >= 12_000L
        else -> age >= 20_000L
    }

    @Test
    fun theFourIntervalsArePinned() {
        assertEquals(8_000L, BackgroundProbeSchedule.intervalMs(631, PrinterOnlineState.UNKNOWN, true))
        assertEquals(8_000L, BackgroundProbeSchedule.intervalMs(8631, PrinterOnlineState.ONLINE, true))
        assertEquals(8_000L, BackgroundProbeSchedule.intervalMs(10631, PrinterOnlineState.OFFLINE, false))
        assertEquals(8_000L, BackgroundProbeSchedule.intervalMs(18631, PrinterOnlineState.BUSY, true))
        assertEquals(10_000L, BackgroundProbeSchedule.intervalMs(631, PrinterOnlineState.BUSY, true))
        assertEquals(10_000L, BackgroundProbeSchedule.intervalMs(631, PrinterOnlineState.DEGRADED, false))
        assertEquals(12_000L, BackgroundProbeSchedule.intervalMs(631, PrinterOnlineState.ONLINE, false))
        assertEquals(20_000L, BackgroundProbeSchedule.intervalMs(631, PrinterOnlineState.ONLINE, true))
    }

    @Test
    fun theBoundaryIsInclusive() {
        assertEquals(false, BackgroundProbeSchedule.due(19_999L, 631, PrinterOnlineState.ONLINE, true))
        assertEquals(true, BackgroundProbeSchedule.due(20_000L, 631, PrinterOnlineState.ONLINE, true))
    }

    @Test
    fun matchesTheOriginalRuleForEveryCombination() {
        val ages = listOf(0L, 7_999L, 8_000L, 9_999L, 10_000L, 11_999L, 12_000L, 19_999L, 20_000L, 60_000L)
        for (port in listOf(0, 631, 9100, 8631, 10631, 18631)) {
            for (state in PrinterOnlineState.entries) {
                for (ping in listOf(true, false)) {
                    for (age in ages) {
                        assertEquals(
                            "port=$port state=$state ping=$ping age=$age",
                            legacyDue(age, port, state, ping),
                            BackgroundProbeSchedule.due(age, port, state, ping)
                        )
                    }
                }
            }
        }
    }
}
