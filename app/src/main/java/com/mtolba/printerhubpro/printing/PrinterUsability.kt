package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth

/**
 * What the printers list may say about whether a printer can be printed to, with the time of the
 * evidence and how long the engine itself treats that evidence as current. A printer with no verdict
 * here is UNKNOWN to the caller: nothing is emitted rather than something adjacent.
 *
 * Only OFFLINE and NEEDS_TRUST are ever produced. The others have no honest source:
 * - USABLE would read as "this will print"; what is known is only that nothing visible is against it
 *   (paper, toner and errors are mostly NOT_REPORTED).
 * - NO_PROTOCOL has no timestamp of its own: the protocol flags are set by discovery and probes and
 *   nothing records when, and lastCapabilitiesSync dates the capability read, not the protocol set.
 *   The submit path still refuses with the same predicate; this is a preview, not the guard.
 * - BUSY_BLOCKS: a BUSY telemetry value does not say the printer refuses jobs.
 * OFFLINE is dated with the latest probe row's ranAt, which is written after the probe returns, so it
 * can be later than the check by the probe's duration: "checked N seconds ago" is slightly young.
 */
enum class UsabilityState { USABLE, OFFLINE, NO_PROTOCOL, NEEDS_TRUST, BUSY_BLOCKS, UNKNOWN }

data class PrinterUsability(val state: UsabilityState, val observedAtMs: Long, val validForMs: Long) {
    fun toBridgeMap(): Map<String, Any> = mapOf(
        "state" to state.name,
        "observedAtMs" to observedAtMs,
        "validForMs" to validForMs
    )
}

/**
 * [probeAtMs] and [probeOnline]/[probeReachable] come from the latest recorded probe of the printer
 * (null when none exists). [protocolsKnown] is the same test the submit path uses to refuse with no
 * known protocol. [needsTrust] is true when a print would be refused for lack of a trusted
 * certificate, false when TLS is not involved or the certificate will be checked, null when that
 * cannot be said. [nowMs] is when local state (pins, settings) was read. [windowMs] is the engine's own
 * re-probe interval for this printer, not a claim about how the printer behaves.
 */
data class UsabilityEvidence(
    val probeAtMs: Long?,
    val probeOnline: PrinterOnlineState?,
    val probeReachable: ReachabilityTruth?,
    val protocolsKnown: Boolean,
    val needsTrust: Boolean?,
    val nowMs: Long,
    val windowMs: Long
)

object PrinterUsabilityPolicy {
    /**
     * Order: OFFLINE, then NEEDS_TRUST. Offline first because trust cannot be answered by a printer that
     * cannot be reached. A printer with no known protocol gets nothing but OFFLINE.
     */
    fun compose(e: UsabilityEvidence): PrinterUsability? {
        val probeAt = e.probeAtMs?.takeIf { it in 1..e.nowMs }
        val offline = e.probeOnline == PrinterOnlineState.OFFLINE || e.probeReachable == ReachabilityTruth.UNREACHABLE
        return when {
            offline && probeAt != null -> PrinterUsability(UsabilityState.OFFLINE, probeAt, e.windowMs)
            e.protocolsKnown && e.needsTrust == true -> PrinterUsability(UsabilityState.NEEDS_TRUST, e.nowMs, e.windowMs)
            else -> null
        }
    }
}
