package com.mtolba.printerhubpro.repo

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
