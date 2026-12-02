package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterOnlineState

/**
 * How old the last probe of a printer may get before the live monitor probes it again. Moved out of
 * PrinterRepository unchanged so it can be tested and so the printers-list usability window uses the
 * same numbers as the monitor.
 */
object BackgroundProbeSchedule {
    /** These endpoint ports are probed as often as an unknown printer, as before the move. */
    private val SIMULATOR_PORTS = setOf(8631, 10631, 18631)

    fun intervalMs(endpointPort: Int, state: PrinterOnlineState, lastPingOk: Boolean): Long = when {
        endpointPort in SIMULATOR_PORTS -> 8_000L
        state == PrinterOnlineState.UNKNOWN -> 8_000L
        state == PrinterOnlineState.DEGRADED || state == PrinterOnlineState.BUSY -> 10_000L
        !lastPingOk -> 12_000L
        else -> 20_000L
    }

    fun due(ageMs: Long, endpointPort: Int, state: PrinterOnlineState, lastPingOk: Boolean): Boolean =
        ageMs >= intervalMs(endpointPort, state, lastPingOk)
}
