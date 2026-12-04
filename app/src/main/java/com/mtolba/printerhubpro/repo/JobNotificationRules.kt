package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.data.NotificationPrefs

/**
 * 21.2: which job notification a lifecycle transition is, and whether the user's per-type switch lets it
 * through. Pure, no Android. The master switch (eventNotificationsEnabled) is checked by the caller first.
 *
 * Rule that must not break: "Print Completed" is sent only for a completion the printer itself reported
 * (statusSource PRINTER and not an estimate). A completion without that is a transport-level acceptance, so it
 * is sent as ACCEPTED and obeys the accepted switch, never the completed one. Written, not compiled, not run.
 */
object JobNotificationRules {
    enum class Kind { ACCEPTED, STARTED, COMPLETED, FAILED, CANCELED }

    /** The kind this transition is, or null when it is not a notifying transition (queued, unknown, pending...). */
    fun kindOf(lifecycleState: String, statusSource: String, truthfulEstimate: Boolean): Kind? =
        when (lifecycleState.trim().uppercase()) {
            "SUBMITTED" -> Kind.ACCEPTED
            "PRINTING" -> Kind.STARTED
            "COMPLETED", "SUCCESS" ->
                if (statusSource.trim().equals("PRINTER", ignoreCase = true) && !truthfulEstimate) Kind.COMPLETED else Kind.ACCEPTED
            "FAILED" -> Kind.FAILED
            "CANCELED" -> Kind.CANCELED
            else -> null
        }

    fun allowed(kind: Kind, prefs: NotificationPrefs): Boolean = when (kind) {
        Kind.ACCEPTED -> prefs.jobAccepted
        Kind.STARTED -> prefs.jobStarted
        Kind.COMPLETED -> prefs.jobCompleted
        Kind.FAILED -> prefs.jobFailed
        // A cancel is the user's own action; it has no switch of its own and keeps its earlier behaviour.
        Kind.CANCELED -> true
    }

    /** The kind to notify, or null when there is nothing to send or the user turned this type off. */
    fun decide(lifecycleState: String, statusSource: String, truthfulEstimate: Boolean, prefs: NotificationPrefs): Kind? =
        kindOf(lifecycleState, statusSource, truthfulEstimate)?.takeIf { allowed(it, prefs) }
}
