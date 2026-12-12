package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * 51.24 host side: the user's own say about what a device is. Pure, no I/O.
 *
 * Four labels are accepted: the three band labels (DiscoveryFingerprint.correctionBand) and
 * "ليست طابعة" (not a printer). The fourth is kept out of DeviceBand on purpose: DeviceBand is
 * what the fingerprint engine decides, and a printer list that cannot show a device is the user's
 * decision, not a verdict the engine can reach. Any other label is refused and nothing is stored.
 * Written, not compiled, not run.
 */
object DeviceOverrides {
    const val NOT_A_PRINTER_LABEL = "ليست طابعة"

    /** The band name the classification row reports for a device the user said is not a printer. */
    const val NOT_A_PRINTER_BAND = "NOT_A_PRINTER"

    /** The key the user said is not a printer. */
    const val NOT_A_PRINTER_KEY = "NOT_A_PRINTER"

    /**
     * 51.63: the four choices as KEYS, so a screen can word them in its own language. The stored value stays the
     * Arabic label for now (see [acceptedLabel]); switching storage to keys is a separate decision with a migration
     * behind it, and this list is what makes that switch a small change later.
     */
    fun validKeys(): List<String> = DeviceBand.values().map { it.name } + NOT_A_PRINTER_KEY

    /**
     * The label as stored, or null when [label] is not one of the four accepted ones.
     *
     * A key is accepted beside the label it stands for, so a screen that speaks the user's language can send
     * CONFIRMED_PRINTER and still store the same value this app has always stored.
     */
    fun acceptedLabel(label: String): String? {
        val trimmed = label.trim()
        if (trimmed == NOT_A_PRINTER_LABEL || trimmed == NOT_A_PRINTER_KEY) return NOT_A_PRINTER_LABEL
        DeviceBand.values().firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
            ?.let { return it.arabicLabel }
        return DiscoveryFingerprint.correctionBand(trimmed)?.arabicLabel
    }

    /** The four labels the UI may offer, in the order it lists them. */
    fun validLabels(): List<String> = DeviceBand.values().map { it.arabicLabel } + NOT_A_PRINTER_LABEL

    /** True when a stored correction says "not a printer" and carries a real date, like every other correction. */
    fun isNotAPrinter(kindOverride: String, kindOverrideAtMs: Long): Boolean =
        kindOverride.trim() == NOT_A_PRINTER_LABEL && kindOverrideAtMs > 0L

    fun isNotAPrinter(device: PrinterDevice): Boolean = isNotAPrinter(device.kindOverride, device.kindOverrideAt)

    /** The printer lists (dashboard, saved printers, print flow) leave out ignored devices and devices the user said are not printers. */
    fun hiddenFromPrinterLists(device: PrinterDevice): Boolean = device.ignored || isNotAPrinter(device)

    /**
     * The row to persist for [kindLabel], or null for a refused label or a time that is not real.
     * The three band labels go through the existing PrinterStateEdits rule unchanged.
     */
    fun withCorrection(device: PrinterDevice, kindLabel: String, correctedAtMs: Long): PrinterDevice? {
        if (correctedAtMs <= 0L) return null
        val label = acceptedLabel(kindLabel) ?: return null
        if (label == NOT_A_PRINTER_LABEL) return device.copy(kindOverride = label, kindOverrideAt = correctedAtMs)
        return PrinterStateEdits.withCorrection(device, label, correctedAtMs)
    }

    /** The band name a correction names (NOT_A_PRINTER included), or null when the label is not accepted. */
    fun bandName(kindLabel: String): String? {
        val label = acceptedLabel(kindLabel) ?: return null
        return if (label == NOT_A_PRINTER_LABEL) NOT_A_PRINTER_BAND else DiscoveryFingerprint.correctionBand(label)?.name
    }

    /** The reply for setDeviceCorrection. [accepted] is true only when the caller has seen the row written. */
    fun correctionPayload(printerId: String, kindLabel: String, correctedAtMs: Long, accepted: Boolean): Map<String, Any?> {
        val label = acceptedLabel(kindLabel)
        val ok = accepted && label != null && correctedAtMs > 0L
        return mapOf(
            "printerId" to printerId,
            "accepted" to ok,
            "kindLabel" to (if (ok) label else ""),
            "band" to (if (ok) bandName(kindLabel) else null),
            "correctedAtMs" to (if (ok) correctedAtMs else 0L),
            "validLabels" to validLabels()
        )
    }
}
