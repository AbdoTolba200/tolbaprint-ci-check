package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.JobCentre

/**
 * The refusals of the one-tap reprint (reprintJob), kept pure so each can be tested.
 *
 * Order matters and is the caller's: the cheap refusals ([beforeProbe]) come first and nothing is probed or sent
 * for them; only a job that passed them has its printer looked up live, and only a printer the live lookup
 * confirms ONLINE is allowed ([afterProbe]). BUSY, DEGRADED, UNKNOWN, NOT_REPORTED, UNSUPPORTED, OFFLINE and a
 * lookup that failed are all "not confirmed available": the reprint is refused and nothing is sent.
 */
object ReprintGate {
    const val JOB_NOT_FOUND = "JOB_NOT_FOUND"
    const val REPRINT_NOT_ALLOWED = "REPRINT_NOT_ALLOWED"
    const val REPRINT_NEEDS_CONFIRMATION = "REPRINT_NEEDS_CONFIRMATION"
    const val PRINTER_NOT_FOUND = "PRINTER_NOT_FOUND"
    const val PRINTER_NOT_CONFIRMED_AVAILABLE = "PRINTER_NOT_CONFIRMED_AVAILABLE"

    data class Refusal(val code: String, val message: String)

    /** Null = go on to the printer lookup. [confirmed] is the user's explicit yes to a possible duplicate. */
    fun beforeProbe(decision: JobCentre.ReprintDecision, confirmed: Boolean): Refusal? = when {
        !decision.allowed -> Refusal(REPRINT_NOT_ALLOWED, decision.reasonAr)
        decision.needsConfirmation && !confirmed -> Refusal(REPRINT_NEEDS_CONFIRMATION, decision.reasonAr)
        else -> null
    }

    /** [printerState] is the printer's onlineTruth after the live lookup, or null when the lookup failed. */
    fun isConfirmedAvailable(printerState: String?): Boolean = printerState?.trim().equals("ONLINE", ignoreCase = true)

    fun afterProbe(printerState: String?): Refusal? =
        if (isConfirmedAvailable(printerState)) null
        else Refusal(
            PRINTER_NOT_CONFIRMED_AVAILABLE,
            "The printer is not confirmed available right now (state: ${printerState?.takeIf { it.isNotBlank() } ?: "not read"}). Nothing was sent."
        )
}
