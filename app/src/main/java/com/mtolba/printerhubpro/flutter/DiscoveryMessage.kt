package com.mtolba.printerhubpro.flutter

/**
 * Stable codes for the discovery state line, so the UI can translate it instead of showing the host's Arabic prose.
 * Only states the host really has are emitted:
 *  - after a scan the user started: scan_done or scan_failed (scanFailed non-null);
 *  - otherwise by what is saved: idle_no_printers (none), connected (at least one confirmed online),
 *    idle_has_printers (saved, none confirmed online).
 * The host has no in-flight, stopped, bootstrap or disconnected state in this map, so those keys are not emitted.
 */
object DiscoveryMessage {
    val KEYS = listOf("idle_no_printers", "idle_has_printers", "connected", "scan_done", "scan_failed")

    fun key(printerCount: Int, onlineCount: Int, scanFailed: Boolean?): String = when {
        scanFailed == true -> "scan_failed"
        scanFailed == false -> "scan_done"
        printerCount <= 0 -> "idle_no_printers"
        onlineCount > 0 -> "connected"
        else -> "idle_has_printers"
    }

    /** Only a failed scan has a detail, and only when the exception carried a message; else null. */
    fun detail(scanFailed: Boolean?, error: String?): String? =
        if (scanFailed == true) error?.takeIf { it.isNotBlank() } else null
}
