package com.mtolba.printerhubpro.service

/**
 * Pure, framework-free description of ONE printer destination that the TolbaPrint
 * system PrintService advertises in OTHER apps' print dialogs (Settings > Printing >
 * TolbaPrint). Everything here comes from the persisted PrinterDevice snapshot —
 * nothing is invented:
 *
 *  - [displayName] is the REAL printer name (custom name > discovered name > ip).
 *    It is never replaced by the app name.
 *  - [statusToken] is the truthful availability token ("IDLE" | "BUSY" | "UNAVAILABLE")
 *    computed by PrintServiceMapping.sessionPrinterStatusToken from
 *    reachabilityTruth/onlineTruth/lastPingOk plus lastSeen freshness. A printer that
 *    is offline, unreachable or whose truth is stale is advertised as UNAVAILABLE —
 *    never as ready.
 *  - Capability fields carry ONLY what the persisted capability snapshot strings
 *    support (media sizes/color/duplex/resolution); the framework-required minimums
 *    (A4+Letter media, 300 DPI resolution, monochrome) are the documented minimal
 *    fallbacks, not fabricated claims.
 *
 * Keeping this free of android.print / android.printservice imports makes the
 * mapping and the diff below unit-testable on the JVM.
 */
data class PrinterSessionSnapshot(
    val printerId: String,
    val displayName: String,
    val description: String,
    val statusToken: String,
    val mediaSizeTokens: List<String>,
    val defaultMediaToken: String,
    val colorSupported: Boolean,
    val defaultColorIsColor: Boolean,
    val duplexLong: Boolean,
    val duplexShort: Boolean,
    /** 6.3: the highest DPI the printer reported, or null when it reported none. */
    val resolutionDpi: Int?,
    /**
     * 6.3: the smallest margin the printer reported, in whole millimetres, or null when it
     * reported none. Null is "no claim", not "no margins".
     */
    val minMarginMm: Int? = null
)

/**
 * Diff engine between the last snapshot SENT to the system and the current snapshot.
 *
 * Framework note (verified against AOSP android.printservice.PrinterDiscoverySession):
 * the session API has NO updatePrinters method — "adding an already added printer
 * updates it", and the framework itself dedupes (it only notifies for new or changed
 * printers). So both new and changed printers are delivered through addPrinters,
 * removals through removePrinters.
 */
object PrinterSessionDiffer {

    data class SessionDiff(
        val added: List<PrinterSessionSnapshot>,
        val updated: List<PrinterSessionSnapshot>,
        val removedIds: List<String>
    )

    /**
     * Diffs [previous] (id -> snapshot as last delivered to the framework) against
     * [current].
     *
     * Rules:
     *  - ids only in current  -> [SessionDiff.added]
     *  - ids in both but with different content -> [SessionDiff.updated] (data-class
     *    equality on every visual field: name, description, status, capabilities)
     *  - ids only in previous -> [SessionDiff.removedIds]
     *  - duplicate ids in current: last one wins (defensive dedupe)
     *  - blank printer ids are skipped so a malformed row can never address a PrinterId
     */
    fun diff(
        previous: Map<String, PrinterSessionSnapshot>,
        current: List<PrinterSessionSnapshot>
    ): SessionDiff {
        val currentById = LinkedHashMap<String, PrinterSessionSnapshot>()
        for (snapshot in current) {
            if (snapshot.printerId.isBlank()) continue
            currentById[snapshot.printerId] = snapshot
        }
        val added = currentById.entries
            .filter { it.key !in previous }
            .map { it.value }
        val updated = currentById.entries
            .filter { it.key in previous && previous[it.key] != it.value }
            .map { it.value }
        val removedIds = previous.keys.filter { it !in currentById }
        return SessionDiff(added = added, updated = updated, removedIds = removedIds)
    }
}
