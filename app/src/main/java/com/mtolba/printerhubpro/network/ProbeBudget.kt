package com.mtolba.printerhubpro.network

/**
 * Spec §51.20: every active verification has a short timeout, a maximum number of
 * attempts, and its own recorded outcome and duration.
 *
 * The scan used to carry its own bound at each call site - 300..1500 ms for the PJL
 * query, 400..1500 for the certificate read, 600..2500 for the protocol probe - so the
 * rule existed three times and drifted. One object owns it now, and the capability label
 * that says whether a protocol was proven or is only a port prior lives here too, because
 * §3.3 forbids presenting an open TCP port as proof that a protocol works.
 *
 * Kept free of android.* so both rules are unit-testable on the JVM.
 */
object ProbeBudget {

    /** No active verification is worth less than this; below it a reply cannot arrive. */
    const val MIN_TIMEOUT_MS = 300

    /** A single check never waits longer than this, whatever the caller asked for. */
    const val MAX_TIMEOUT_MS = 2500

    /**
     * One attempt per stage. Nothing in the verification path retries: a second attempt at
     * a device that stayed silent only doubles the wait, and a retry loop over a LAN of
     * 254 hosts is what turns a scan into a battery drain.
     */
    const val ATTEMPTS_PER_STAGE = 1

    /** The one bound every active verification uses. */
    fun clampTimeout(timeoutMs: Int): Int = timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)

    /**
     * §3.3: "an open TCP port is not proof that the protocol works". A protocol the probe
     * answered keeps its name; one that is only implied by a listening port says so.
     */
    fun capabilityLabel(protocol: String, proven: Boolean): String =
        if (proven) protocol else "$protocol (port only)"
}
