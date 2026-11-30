package com.mtolba.printerhubpro.repo

/**
 * I-6 (spec §21): pure decision logic for printer-alert notifications
 * (offline / paper-out / toner-low) raised from the live-monitor and verify
 * paths. Free of Android imports so it is unit-testable with plain JUnit.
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
    TONER_LOW
}

/** The three alert-relevant truth flags of one printer observation. */
data class PrinterAlertState(
    val offline: Boolean = false,
    val paperOut: Boolean = false,
    val tonerLow: Boolean = false
) {
    companion object {
        /**
         * Maps truth enum names (as stored on PrinterDevice) into alert flags.
         * Only explicitly-reported degraded states count: OFFLINE truth, EMPTY
         * paper truth, LOW consumables truth. UNKNOWN/NOT_REPORTED are NOT alerts.
         */
        fun fromTruths(onlineTruth: String, paperTruth: String, consumablesTruth: String): PrinterAlertState {
            return PrinterAlertState(
                offline = onlineTruth.trim().equals("OFFLINE", ignoreCase = true),
                paperOut = paperTruth.trim().equals("EMPTY", ignoreCase = true),
                tonerLow = consumablesTruth.trim().equals("LOW", ignoreCase = true)
            )
        }
    }
}

/** Per-event notification gates from SettingsStore (ANDed with the master switch by [PrinterAlertTransitions]). */
data class PrinterAlertGates(
    val masterEnabled: Boolean,
    val printerOffline: Boolean,
    val paperOut: Boolean,
    val tonerLow: Boolean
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
        }
    }

    /** A transition into the alert state: previously false, now true, not already notified as true. */
    private fun entersAlert(previous: Boolean, current: Boolean, lastNotified: Boolean?): Boolean {
        return current && !previous && lastNotified != true
    }
}
