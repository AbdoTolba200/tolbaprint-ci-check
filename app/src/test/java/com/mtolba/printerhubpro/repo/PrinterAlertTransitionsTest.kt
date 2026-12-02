package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.data.NotificationPrefs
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
        tonerLow = true,
        errorRaised = true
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

    @Test
    fun `an error transition raises ERROR_RAISED exactly once`() {
        val erroring = PrinterAlertState(errorRaised = true)

        assertEquals(listOf(PrinterAlertKind.ERROR_RAISED), compute(PrinterAlertState(), erroring))
        // Same degraded state again on the next cycle, with the row already rewritten.
        assertTrue(compute(erroring, erroring).isEmpty())
        // Same state again with a stale row: the last-notified map is what stops the repeat.
        assertTrue(compute(PrinterAlertState(), erroring, lastNotified = erroring).isEmpty())
    }

    @Test
    fun `the error gate off silences the error and leaves the other events alone`() {
        val alerts = compute(
            previous = PrinterAlertState(),
            current = PrinterAlertState(paperOut = true, errorRaised = true),
            gates = allGates.copy(errorRaised = false)
        )

        assertEquals(listOf(PrinterAlertKind.PAPER_OUT), alerts)
    }

    @Test
    fun `an error is not raised by a warning, an unknown or a silent printer`() {
        val warning = PrinterAlertState.fromTruths("ONLINE", "NOT_REPORTED", "NOT_REPORTED", errorTruth = "WARNING")
        val unknown = PrinterAlertState.fromTruths("ONLINE", "NOT_REPORTED", "NOT_REPORTED", errorTruth = "UNKNOWN")
        val silent = PrinterAlertState.fromTruths("ONLINE", "NOT_REPORTED", "NOT_REPORTED")
        val reported = PrinterAlertState.fromTruths("ONLINE", "NOT_REPORTED", "NOT_REPORTED", errorTruth = "ERROR")

        assertFalse("a warning is not a failure", warning.errorRaised)
        assertFalse("unknown is not an error", unknown.errorRaised)
        assertFalse("a caller that reports nothing must not raise an error", silent.errorRaised)
        assertTrue(reported.errorRaised)
    }

    @Test
    fun `a cleared error then a new one notifies again`() {
        // Recovery is not an alert, and the map records the recovered state, so the next
        // failure is a new event rather than a repeat of the old one.
        assertTrue(compute(PrinterAlertState(errorRaised = true), PrinterAlertState()).isEmpty())
        val relapse = compute(
            previous = PrinterAlertState(),
            current = PrinterAlertState(errorRaised = true),
            lastNotified = PrinterAlertState()
        )
        assertEquals(listOf(PrinterAlertKind.ERROR_RAISED), relapse)
    }

    // ---- Row 21.2: the seam between what the user stored and what the alert path reads ----

    private fun gatesFrom(
        master: Boolean = true,
        printerOffline: Boolean = true,
        paperOut: Boolean = true,
        tonerLow: Boolean = true,
        criticalError: Boolean = true
    ) = gatesFromNotificationPrefs(
        masterEnabled = master,
        prefs = NotificationPrefs(
            printerOffline = printerOffline,
            paperOut = paperOut,
            tonerLow = tonerLow,
            criticalError = criticalError
        )
    )

    @Test
    fun `a stored critical error switch reaches the error gate, on and off`() {
        // The switch has existed since the setting did and was read by nothing for that whole time,
        // so this is the one line whose absence the rest of the suite could not see.
        assertTrue(gatesFrom(criticalError = true).errorRaised)
        assertFalse(gatesFrom(criticalError = false).errorRaised)
    }

    @Test
    fun `the master switch reaches the gates unchanged`() {
        assertTrue(gatesFrom(master = true).masterEnabled)
        assertFalse(gatesFrom(master = false).masterEnabled)
    }

    @Test
    fun `each stored per-event switch reaches its own gate and leaves the others alone`() {
        val offline = gatesFrom(printerOffline = false)
        assertFalse(offline.printerOffline)
        assertTrue(offline.paperOut)
        assertTrue(offline.tonerLow)
        assertTrue(offline.errorRaised)

        val paper = gatesFrom(paperOut = false)
        assertTrue(paper.printerOffline)
        assertFalse(paper.paperOut)
        assertTrue(paper.tonerLow)
        assertTrue(paper.errorRaised)

        val toner = gatesFrom(tonerLow = false)
        assertTrue(toner.printerOffline)
        assertTrue(toner.paperOut)
        assertFalse(toner.tonerLow)
        assertTrue(toner.errorRaised)

        val error = gatesFrom(criticalError = false)
        assertTrue(error.printerOffline)
        assertTrue(error.paperOut)
        assertTrue(error.tonerLow)
        assertFalse(error.errorRaised)
    }

    @Test
    fun `the gates the function builds are the gates the alert path acts on`() {
        // End to end inside the pure layer: a stored switch that is off silences the event, and one
        // that is on lets it through. Still no repository, no database, no printer.
        val silenced = compute(
            previous = PrinterAlertState(),
            current = PrinterAlertState(errorRaised = true),
            gates = gatesFrom(criticalError = false)
        )
        val allowed = compute(
            previous = PrinterAlertState(),
            current = PrinterAlertState(errorRaised = true),
            gates = gatesFrom(criticalError = true)
        )

        assertTrue(silenced.isEmpty())
        assertEquals(listOf(PrinterAlertKind.ERROR_RAISED), allowed)
    }
}
