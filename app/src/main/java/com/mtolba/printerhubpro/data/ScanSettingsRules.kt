package com.mtolba.printerhubpro.data

import com.mtolba.printerhubpro.model.AppSettings

/**
 * Row 20.2: which network scan edits the host accepts. An edit that fails a rule is left out, the
 * stored value stays as it was, and the settings snapshot answers with the stored value, so the UI
 * can tell the user the change was not kept. Nothing is clamped into a different value.
 */
internal object ScanSettingsRules {
    const val TIMEOUT_MIN_MS = 100
    const val TIMEOUT_MAX_MS = 10_000
    const val RANGE_MIN = 1
    const val RANGE_MAX = 254

    private val SUBNET = Regex("""^\d{1,3}\.\d{1,3}\.\d{1,3}$""")

    /** A /24 prefix such as 192.168.1: three octets, each 0..255, written without leading junk. */
    fun validSubnet(value: String): Boolean {
        if (!SUBNET.matches(value)) return false
        return value.split('.').all { it.toInt() in 0..255 }
    }

    /** Start and end are applied together or not at all, since each is checked against the other. */
    fun validRange(start: Int, end: Int): Boolean =
        start in RANGE_MIN..RANGE_MAX && end in RANGE_MIN..RANGE_MAX && start <= end

    fun validTimeout(ms: Int): Boolean = ms in TIMEOUT_MIN_MS..TIMEOUT_MAX_MS

    fun apply(
        current: AppSettings,
        subnet: String?,
        start: Int?,
        end: Int?,
        timeoutMs: Int?
    ): AppSettings {
        var next = current
        if (subnet != null && validSubnet(subnet.trim())) {
            next = next.copy(defaultSubnet = subnet.trim())
        }
        if (start != null || end != null) {
            val newStart = start ?: current.scanStart
            val newEnd = end ?: current.scanEnd
            if (validRange(newStart, newEnd)) next = next.copy(scanStart = newStart, scanEnd = newEnd)
        }
        if (timeoutMs != null && validTimeout(timeoutMs)) next = next.copy(timeoutMs = timeoutMs)
        return next
    }
}