package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * §51.24/§51.29: the two user-owned edits on a device row that a later discovery merge must not
 * undo - the band correction and the ignore flag.
 *
 * These functions return the row to persist; they do not persist it. The repository already owns
 * the write, and it is the same pair `renamePrinter` and `setDefaultPrinter` use:
 *
 *     val row = printerDao.getById(id) ?: return
 *     printerDao.upsert(PrinterStateEdits.withIgnored(row, ignored = true))
 *
 * Keeping the copy rules here (rather than in the repository) means the rules that make a
 * correction usable - a label that resolves to one of the three bands, a real timestamp - are the
 * same rules the bridge checks, and they are unit-testable on the JVM. Nothing is stored that
 * would later be read back as a classification the user never made.
 */
object PrinterStateEdits {

    /** The row with the ignore flag set. The band, the evidence and the timestamps are untouched. */
    fun withIgnored(device: PrinterDevice, ignored: Boolean): PrinterDevice =
        device.copy(ignored = ignored)

    /**
     * The row with a user correction stored, or null when the label is not one of the three band
     * labels or the timestamp is not a real time. A refused correction leaves the row alone.
     */
    fun withCorrection(device: PrinterDevice, kindLabel: String, correctedAtMs: Long): PrinterDevice? {
        val band = DiscoveryFingerprint.correctionBand(kindLabel) ?: return null
        if (correctedAtMs <= 0L) return null
        return device.copy(kindOverride = band.arabicLabel, kindOverrideAt = correctedAtMs)
    }

    /** The row with the correction removed, back to the band its own evidence supports. */
    fun withoutCorrection(device: PrinterDevice): PrinterDevice =
        device.copy(kindOverride = "", kindOverrideAt = 0L)

    /**
     * True when this row would be listed at all (§51.29): an ignored device stays hidden until
     * the user un-ignores it, whatever its evidence says.
     */
    fun isHiddenByUser(device: PrinterDevice): Boolean = device.ignored
}
