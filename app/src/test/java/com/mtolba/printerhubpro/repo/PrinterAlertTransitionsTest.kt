package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * I-6 (spec §21): offline/paper-out/toner-low notifications fire ONLY on a
 * false→true truth transition AND only when the per-event gate AND the master
 * switch are on. A persistent degraded state must never re-notify on the next
 * monitor cycle (last-notified-state guard).
 */
class PrinterAlertTransitionsTest {

    private val allGates = PrinterAlertGates(
        masterEnabled = true,
        printerOffline = true,
        paperOut = true,
        tonerLow = true
    )

    private fun compute(
        previous: PrinterAlertState,
        current: PrinterAlertState,
        lastNotified: PrinterAlertState? = null,
        gates: PrinterAlertGates = allGates
    ): List<PrinterAlertKind> {
        return PrinterAlertTransitions.computeAlerts(
            PrinterAlertTransitions.Request(previous, current, lastNotified, gates)
        )
    }

    @Test
    fun `transition into offline triggers exactly once`() {
        val alerts = compute(
            previous = PrinterAlertState(offline = false),
            current = PrinterAlertState(offline = true)
        )
        assertEquals(listOf(PrinterAlertKind.PRINTER_OFFLINE), alerts)
    }

    @Test
    fun `second cycle with the same degraded state does not re-notify`() {
        val current = PrinterAlertState(offline = true)
        val alerts = compute(previous = current, current = current)
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun `last-notified guard blocks re-notification even when the db row was not rewritten`() {
        // Cycle 1 notified offline=true; a repeat probe sees previous=false again
        // (stale row) but the last-notified map says the alert is already out.
        val alerts = compute(
            previous = PrinterAlertState(offline = false),
            current = PrinterAlertState(offline = true),
            lastNotified = PrinterAlertState(offline = true)
        )
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun `recovery then relapse notifies again`() {
        val alerts = compute(
            previous = PrinterAlertState(offline = true),
            current = PrinterAlertState(offline = false)
        )
        assertTrue(alerts.isEmpty()) // recovery is not an alert
        val relapse = compute(
            previous = PrinterAlertState(offline = false),
            current = PrinterAlertState(offline = true),
            lastNotified = PrinterAlertState(offline = false)
        )
        assertEquals(listOf(PrinterAlertKind.PRINTER_OFFLINE), relapse)
    }

    @Test
    fun `paper out and toner low transitions raise their own kinds`() {
        val alerts = compute(
            previous = PrinterAlertState(),
            current = PrinterAlertState(paperOut = true, tonerLow = true)
        )
        assertEquals(
            listOf(PrinterAlertKind.PAPER_OUT, PrinterAlertKind.TONER_LOW),
            alerts
        )
    }

    @Test
    fun `per-event gate off silences that event only`() {
        val gates = allGates.copy(paperOut = false)
        val alerts = compute(
            previous = PrinterAlertState(),
            current = PrinterAlertState(offline = true, paperOut = true),
            gates = gates
        )
        assertEquals(listOf(PrinterAlertKind.PRINTER_OFFLINE), alerts)
    }

    @Test
    fun `master switch off silences everything`() {
        val alerts = compute(
            previous = PrinterAlertState(),
            current = PrinterAlertState(offline = true, paperOut = true, tonerLow = true),
            gates = allGates.copy(masterEnabled = false)
        )
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun `unknown and not reported truth states are not alerts`() {
        val state = PrinterAlertState.fromTruths(
            onlineTruth = "UNKNOWN",
            paperTruth = "NOT_REPORTED",
            consumablesTruth = "NOT_REPORTED"
        )
        assertFalse(state.offline)
        assertFalse(state.paperOut)
        assertFalse(state.tonerLow)
    }

    @Test
    fun `fromTruths maps only the explicit degraded states`() {
        val state = PrinterAlertState.fromTruths(
            onlineTruth = "OFFLINE",
            paperTruth = "EMPTY",
            consumablesTruth = "LOW"
        )
        assertTrue(state.offline)
        assertTrue(state.paperOut)
        assertTrue(state.tonerLow)
    }
}
