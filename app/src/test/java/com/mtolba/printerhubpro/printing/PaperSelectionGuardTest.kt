package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperSelectionGuardTest {

    private fun tray(
        size: String? = "A4",
        type: String? = "plain",
        level: Int? = 60,
        ready: Boolean? = true
    ) = ReportedTray("t1", "Tray 1", size, type, level, ready, "SNMP", 5)

    @Test
    fun `matching tray is compatible and says the type is only declared`() {
        val result = PaperSelectionGuard.verifyManualTray(JobNeeds(pages = 3, mediaSize = "A4", mediaType = "plain"), tray())
        assertTrue(result.compatible)
        assertTrue(result.reasons.any { it.code == "TRAY_TYPE_DECLARED" })
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `size mismatch is incompatible`() {
        val result = PaperSelectionGuard.verifyManualTray(JobNeeds(mediaSize = "A4"), tray(size = "Letter"))
        assertFalse(result.compatible)
        assertEquals("TRAY_SIZE_MISMATCH", result.reasons.single().code)
    }

    @Test
    fun `type mismatch is incompatible`() {
        val result = PaperSelectionGuard.verifyManualTray(JobNeeds(mediaType = "plain"), tray(type = "photo"))
        assertFalse(result.compatible)
        assertEquals("TRAY_TYPE_MISMATCH", result.reasons.single().code)
    }

    @Test
    fun `unreported size is a warning not a refusal`() {
        val result = PaperSelectionGuard.verifyManualTray(JobNeeds(mediaSize = "A4"), tray(size = null))
        assertTrue(result.compatible)
        assertTrue(result.warnings.any { it.code == "TRAY_SIZE_UNKNOWN" })
    }

    @Test
    fun `tray not ready is incompatible`() {
        val result = PaperSelectionGuard.verifyManualTray(JobNeeds(), tray(ready = false))
        assertFalse(result.compatible)
        assertEquals("TRAY_NOT_READY", result.reasons.single().code)
    }

    @Test
    fun `low paper is a warning`() {
        val result = PaperSelectionGuard.verifyManualTray(JobNeeds(), tray(level = 8))
        assertTrue(result.compatible)
        assertTrue(result.warnings.any { it.code == "TRAY_LOW" })
    }

    @Test
    fun `missing tray is refused`() {
        val result = PaperSelectionGuard.verifyManualTray(JobNeeds(), null)
        assertFalse(result.compatible)
        assertEquals("TRAY_UNKNOWN", result.reasons.single().code)
    }

    @Test
    fun `monochrome is suggested only when colour is low and black is fine`() {
        val needs = JobNeeds(pages = 5, colorContent = true)
        val lowCyan = PrinterSnapshot(
            printerId = "p1", displayName = "P1",
            supplies = listOf(
                ReportedSupply("K", SupplyKind.TONER, 80, "SNMP", 5),
                ReportedSupply("C", SupplyKind.TONER, 3, "SNMP", 5)
            )
        )
        val suggestion = PaperSelectionGuard.suggestMonochrome(needs, lowCyan)
        assertNotNull(suggestion)
        assertEquals("MONO_FALLBACK_AVAILABLE", suggestion!!.code)
        assertTrue(suggestion.textAr.contains("C"))

        val blackAlsoLow = PrinterSnapshot(
            printerId = "p1", displayName = "P1",
            supplies = listOf(
                ReportedSupply("K", SupplyKind.TONER, 2, "SNMP", 5),
                ReportedSupply("C", SupplyKind.TONER, 3, "SNMP", 5)
            )
        )
        assertNull(PaperSelectionGuard.suggestMonochrome(needs, blackAlsoLow))
        assertNull(PaperSelectionGuard.suggestMonochrome(JobNeeds(colorContent = false), lowCyan))
    }
}
