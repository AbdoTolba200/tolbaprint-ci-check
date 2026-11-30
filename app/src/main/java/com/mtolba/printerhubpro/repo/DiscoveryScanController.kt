package com.mtolba.printerhubpro.repo

/**
 * I-2 (spec §3): cooperative cancellation state for PrinterRepository.scanNow.
 *
 * Kept as a tiny standalone class (no Android imports) so the flag/coordination
 * semantics are unit-testable with plain JUnit:
 *  - `cancel()` returns true only when a scan was actually in flight, which is the
 *    honest "cancelled" value the stopDiscovery bridge response reports;
 *  - `begin()` resets the cancel flag, so a cancel request issued while no scan is
 *    running never suppresses the NEXT scan.
 *
 * The controller is a plain mutable flag holder; PrinterRepository owns the single
 * instance and passes `controller::isCancelled` down into the discovery pipeline
 * (AndroidDiscoveryTools.discoverAll) and checks it between its own loop stages.
 */
class DiscoveryScanController {

    @Volatile
    private var scanInFlight: Boolean = false

    @Volatile
    private var cancelled: Boolean = false

    /** True while a scanNow() pass is running. */
    val isScanInFlight: Boolean
        get() = scanInFlight

    /** True when the in-flight scan (or the next one to begin, if flagged while idle) should stop. */
    val isCancelled: Boolean
        get() = cancelled

    /** Marks the start of a scan pass: clears any stale cancel request. */
    fun begin() {
        cancelled = false
        scanInFlight = true
    }

    /** Marks the end of a scan pass. */
    fun end() {
        scanInFlight = false
        cancelled = false
    }

    /**
     * Requests cancellation. Returns true when a scan was in flight and is now
     * flagged to stop, false when no scan was running (the request still arms the
     * flag defensively, but there is nothing to cancel right now).
     */
    fun cancel(): Boolean {
        val wasInFlight = scanInFlight
        cancelled = true
        return wasInFlight
    }
}
