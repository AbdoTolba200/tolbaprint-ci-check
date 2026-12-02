package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.data.NotificationPrefs

/**
 * I-6 (spec §21): pure decision logic for printer-alert notifications
 * (offline / paper-out / toner-low / reported error) raised from the live-monitor
 * and verify paths. Free of Android imports so it is unit-testable with plain JUnit.
 *
 * Anti-spam rule: a notification fires ONLY on a false→true transition of the
 * underlying truth state, AND only when the per-event settings gate (ANDed with
 * the master eventNotificationsEnabled switch) is on. The caller additionally
 * keeps a per-printer last-notified-state map and passes it in as
 * [PrinterAlertTransitions.Request.lastNotified], so a repeat probe of the same
 * degraded state never notifies twice even when the DB row was not rewritten
 * between cycles.
 */
enum class PrinterAlertKind {
    PRINTER_OFFLINE,
    PAPER_OUT,
    TONER_LOW,

    /**
     * Spec §21 row 21.2 names this event "Critical Printer Error" and requires both a
     * notification for it and a per-type switch the user controls. It is emitted as
     * ERROR_RAISED, not CRITICAL, because the app's telemetry has no severity above ERROR:
     * PrinterDevice.errorTruth is one of NONE / WARNING / ERROR / UNKNOWN / NOT_REPORTED /
     * UNSUPPORTED, and calling every reported error "critical" would be the same lie as
     * showing 0 for an unknown supply level. The event is real and named for what it is.
     * If the telemetry later distinguishes severity, a critical member can be added beside
     * this one and the switch that gates it already exists.
     */
    ERROR_RAISED
}

/** The four alert-relevant truth flags of one printer observation. */
data class PrinterAlertState(
    val offline: Boolean = false,
    val paperOut: Boolean = false,
    val tonerLow: Boolean = false,
    val errorRaised: Boolean = false
) {
    companion object {
        /**
         * Maps truth enum names (as stored on PrinterDevice) into alert flags.
         * Only explicitly-reported degraded states count: OFFLINE truth, EMPTY
         * paper truth, LOW consumables truth, ERROR error truth. UNKNOWN/NOT_REPORTED
         * are NOT alerts, and WARNING is not one either - a printer that says it is
         * warning is not a printer that says it has failed.
         *
         * [errorTruth] defaults to empty on purpose: a caller that has not been taught
         * about errors yet reads as "nothing reported", which is the honest reading and
         * keeps the existing call sites and tests compiling unchanged.
         */
        fun fromTruths(
            onlineTruth: String,
            paperTruth: String,
            consumablesTruth: String,
            errorTruth: String = ""
        ): PrinterAlertState {
            return PrinterAlertState(
                offline = onlineTruth.trim().equals("OFFLINE", ignoreCase = true),
                paperOut = paperTruth.trim().equals("EMPTY", ignoreCase = true),
                tonerLow = consumablesTruth.trim().equals("LOW", ignoreCase = true),
                errorRaised = errorTruth.trim().equals("ERROR", ignoreCase = true)
            )
        }
    }
}

/** Per-event notification gates from SettingsStore (ANDed with the master switch by [PrinterAlertTransitions]). */
data class PrinterAlertGates(
    val masterEnabled: Boolean,
    val printerOffline: Boolean,
    val paperOut: Boolean,
    val tonerLow: Boolean,
    /**
     * Row 21.2's user-controllable "Critical Printer Error" switch, stored since the setting
     * existed but never read until now. Defaults to false so a caller that has not been taught
     * about the error alert cannot turn it on by omission.
     */
    val errorRaised: Boolean = false
)

/**
 * Row 21.2: the gates, built from what the user stored and nothing else.
 *
 * A pure function on purpose, and the reason is a specific failure rather than tidiness. The part of
 * this feature that goes missing is never the enum member or the branch that shows a notification:
 * it is the one line at the call site that reads the stored switch and hands it to the alert path.
 * That line was absent from a tree once, and the suite was green - 1534 tests, one pre-existing
 * failure - because every test drove [PrinterAlertTransitions] and [PrinterEventNotifications]
 * directly and none of them touched the place where the switch is read. A function that takes the
 * snapshot and returns the gates can be tested without a repository, a database or a printer, so a
 * dropped switch fails at test time instead of at the user's printer.
 *
 * What it does not prove: that the notification actually reaches the user when a printer reports
 * ERROR. That needs a device or an instrumentation harness, and this test does not stand in for it.
 */
fun gatesFromNotificationPrefs(masterEnabled: Boolean, prefs: NotificationPrefs): PrinterAlertGates =
    PrinterAlertGates(
        masterEnabled = masterEnabled,
        printerOffline = prefs.printerOffline,
        paperOut = prefs.paperOut,
        tonerLow = prefs.tonerLow,
        // The switch that existed since the setting did and that nothing read, because the event it
        // gates was never emitted. It is stored under a60_alert_critical_enabled; the key name is
        // historical and the property is criticalError.
        errorRaised = prefs.criticalError
    )

object PrinterAlertTransitions {

    data class Request(
        val previous: PrinterAlertState,
        val current: PrinterAlertState,
        val lastNotified: PrinterAlertState?,
        val gates: PrinterAlertGates
    )

    /**
     * Returns the alert kinds that must notify for this transition. Empty list =
     * stay silent (no transition, gate off, or already notified for this state).
     */
    fun computeAlerts(request: Request): List<PrinterAlertKind> {
        if (!request.gates.masterEnabled) return emptyList()
        return buildList {
            if (request.gates.printerOffline && entersAlert(request.previous.offline, request.current.offline, request.lastNotified?.offline)) {
                add(PrinterAlertKind.PRINTER_OFFLINE)
            }
            if (request.gates.paperOut && entersAlert(request.previous.paperOut, request.current.paperOut, request.lastNotified?.paperOut)) {
                add(PrinterAlertKind.PAPER_OUT)
            }
            if (request.gates.tonerLow && entersAlert(request.previous.tonerLow, request.current.tonerLow, request.lastNotified?.tonerLow)) {
                add(PrinterAlertKind.TONER_LOW)
            }
            if (request.gates.errorRaised && entersAlert(request.previous.errorRaised, request.current.errorRaised, request.lastNotified?.errorRaised)) {
                add(PrinterAlertKind.ERROR_RAISED)
            }
        }
    }

    /** A transition into the alert state: previously false, now true, not already notified as true. */
    private fun entersAlert(previous: Boolean, current: Boolean, lastNotified: Boolean?): Boolean {
        return current && !previous && lastNotified != true
    }
}
