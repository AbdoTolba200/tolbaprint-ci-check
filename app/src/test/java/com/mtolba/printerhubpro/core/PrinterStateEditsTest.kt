package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.24/§51.29: the user's two edits. A correction that does not resolve to a band is refused
 * rather than stored, and the ignore flag is the row's own flag - nothing else is touched.
 */
class PrinterStateEditsTest {

    private fun device() = PrinterDevice(name = "Printer", ip = "192.168.1.9")

    @Test
    fun theIgnoreFlagIsTheOnlyThingTheIgnoreEditChanges() {
        val before = device().copy(diagnosticsJson = "{\"band\":\"PRINTER_CANDIDATE\"}", ippSupported = true)
        val after = PrinterStateEdits.withIgnored(before, ignored = true)
        assertTrue(after.ignored)
        assertTrue(PrinterStateEdits.isHiddenByUser(after))
        assertEquals(before.diagnosticsJson, after.diagnosticsJson)
        assertEquals(before.ippSupported, after.ippSupported)
        assertEquals(before.kindOverride, after.kindOverride)
    }

    @Test
    fun unIgnoringRestoresTheRow() {
        val after = PrinterStateEdits.withIgnored(device().copy(ignored = true), ignored = false)
        assertFalse(after.ignored)
        assertFalse(PrinterStateEdits.isHiddenByUser(after))
    }

    @Test
    fun aCorrectionStoresTheBandLabelAndItsTime() {
        val corrected = PrinterStateEdits.withCorrection(
            device(),
            kindLabel = "طابعة مؤكدة",
            correctedAtMs = 1_700_000_000_000L
        )
        assertEquals("طابعة مؤكدة", corrected?.kindOverride)
        assertEquals(1_700_000_000_000L, corrected?.kindOverrideAt)
        // The stored row must read back as the band the user chose.
        assertEquals(
            DeviceBand.CONFIRMED_PRINTER,
            DiscoveryFingerprint.bandForRow(corrected!!.kindOverride, corrected.kindOverrideAt, "{}")
        )
    }

    @Test
    fun aLabelThatIsNotOneOfTheThreeBandsIsRefused() {
        assertNull(PrinterStateEdits.withCorrection(device(), kindLabel = "طابعة", correctedAtMs = 1L))
        assertNull(PrinterStateEdits.withCorrection(device(), kindLabel = "", correctedAtMs = 1L))
        assertNull(
            "the enum name is not a label the user can pick",
            PrinterStateEdits.withCorrection(device(), kindLabel = "CONFIRMED_PRINTER", correctedAtMs = 1L)
        )
    }

    @Test
    fun aCorrectionWithoutARealTimeIsRefused() {
        assertNull(PrinterStateEdits.withCorrection(device(), kindLabel = "جهاز محتمل", correctedAtMs = 0L))
        assertNull(PrinterStateEdits.withCorrection(device(), kindLabel = "جهاز محتمل", correctedAtMs = -5L))
    }

    @Test
    fun clearingACorrectionReturnsTheRowToItsOwnEvidence() {
        val corrected = PrinterStateEdits.withCorrection(device(), "جهاز غير معروف", 1_700_000_000_000L)!!
        val cleared = PrinterStateEdits.withoutCorrection(corrected)
        assertEquals("", cleared.kindOverride)
        assertEquals(0L, cleared.kindOverrideAt)
        assertNull(
            DiscoveryFingerprint.bandForRow(cleared.kindOverride, cleared.kindOverrideAt, "{}")
        )
    }

    @Test
    fun theThreeCorrectionLabelsAreTheBandLabels() {
        assertEquals(
            listOf("طابعة مؤكدة", "جهاز محتمل", "جهاز غير معروف"),
            DeviceBand.values().map { it.arabicLabel }
        )
    }
}
