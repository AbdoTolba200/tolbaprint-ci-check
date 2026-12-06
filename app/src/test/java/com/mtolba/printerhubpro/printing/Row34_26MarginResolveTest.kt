package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.model.safeProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.26: the picker's answer comes from the host, in both languages, from the same rule that clamps
 * the payload - and the path it describes is the path the send will use.
 *
 * The screen must not decide availability itself: a second rule agrees with the first only until one of
 * them changes, and then the screen states a fact about a job that prints differently. Every case below
 * is the host's answer, not a rendering of it.
 */
class Row34_26MarginResolveTest {

    private fun printer() = PrinterDevice(
        name = "HP LaserJet",
        ip = "192.168.1.50",
        rawSupported = true,
        ippSupported = true,
        lpdSupported = false,
        capabilityTruth = "AVAILABLE"
    )

    @Test
    fun `a blank protocol resolves to the printer's own, so the preview and the send agree`() {
        val device = printer()
        // submitPrintPlan resolves the job's token through safeProtocol and then the printer's own
        // protocol; a blank token and the printer's default token must land on the same path.
        val fromBlank = device.resolveRequestedProtocol(safeProtocol(""))
        val fromDefault = device.resolveRequestedProtocol(safeProtocol(device.defaultProtocol.name))
        val fromAuto = device.resolveRequestedProtocol(safeProtocol("AUTO"))
        assertEquals(fromDefault, fromBlank)
        assertEquals(fromDefault, fromAuto)
        assertEquals(MarginPolicy.pathFor(fromDefault), MarginPolicy.pathFor(fromBlank))
    }

    @Test
    fun `nothing chosen claims nothing, and the path still says what it can do`() {
        val ipp = MarginPolicy.describe(MarginPath.IPP, printerMinMarginMm = 5, requestedMm = null)
        assertTrue(ipp.canCarry)
        assertNull(ipp.requestedMm)
        assertNull(ipp.appliedMm)
        assertNull(ipp.limitSource)
        assertFalse(ipp.clamped)
        // IPP can carry the number but nothing sends it yet, and that is what the user is told.
        assertEquals(MarginPolicy.IPP_NOT_SENT_YET_NOTE, ipp.noteAr)
        assertEquals(MarginPolicy.IPP_NOT_SENT_YET_NOTE_EN, ipp.noteEn)
        assertFalse(ipp.absentCollapsesToZero)
    }

    @Test
    fun `a byte path cannot carry a margin and says why instead of showing an unavailable`() {
        val bytes = MarginPolicy.describe(MarginPath.BYTES_ONLY, printerMinMarginMm = null, requestedMm = 8)
        assertFalse(bytes.canCarry)
        assertEquals(MarginLimitSource.PATH_CANNOT_CARRY, bytes.limitSource)
        assertEquals(8, bytes.requestedMm)
        assertEquals(0, bytes.appliedMm)
        assertFalse(bytes.clamped)
        assertEquals(MarginPolicy.NOT_AVAILABLE_NOTE, bytes.noteAr)
        assertEquals(MarginPolicy.NOT_AVAILABLE_NOTE_EN, bytes.noteEn)
        assertNotEquals(bytes.noteAr, bytes.noteEn)
    }

    @Test
    fun `a clamped request reports both numbers in both languages and is never a refusal`() {
        val ipp = MarginPolicy.describe(MarginPath.IPP, printerMinMarginMm = 5, requestedMm = 2)
        assertTrue(ipp.canCarry)
        assertTrue(ipp.clamped)
        assertEquals(MarginLimitSource.PRINTER_ADVERTISED, ipp.limitSource)
        assertEquals(2, ipp.requestedMm)
        assertEquals(5, ipp.appliedMm)
        assertTrue(ipp.noteAr.contains("5") && ipp.noteAr.contains("2"))
        assertTrue(ipp.noteEn.contains("5") && ipp.noteEn.contains("2"))
        assertTrue(ipp.noteEn.contains("printer"))
    }

    @Test
    fun `the framework path applies zero as a real request and cannot tell it from absent`() {
        val android = MarginPolicy.describe(MarginPath.ANDROID_PRINT_ATTRIBUTES, null, requestedMm = 0)
        assertTrue(android.canCarry)
        assertEquals(MarginLimitSource.APP_CHOSEN, android.limitSource)
        assertEquals(0, android.appliedMm)
        assertFalse(android.clamped)
        assertEquals("", android.noteAr)
        assertEquals("", android.noteEn)
        // NO_MARGINS is an explicit zero-margin attribute, so on this path absent and zero are one fact.
        assertTrue(android.absentCollapsesToZero)
    }

    @Test
    fun `a protocol the printer does not support resolves to one it does, not to IPP by assumption`() {
        val ippOnly = PrinterDevice(
            name = "IPP only",
            ip = "192.168.1.51",
            rawSupported = false,
            ippSupported = true,
            lpdSupported = false,
            capabilityTruth = "AVAILABLE"
        )
        val resolved = ippOnly.resolveRequestedProtocol(safeProtocol("RAW"))
        assertEquals(PrinterProtocol.IPP, resolved)
        assertEquals(MarginPath.IPP, MarginPolicy.pathFor(resolved))
    }

    @Test
    fun `the margin control is offered only on the path that honours it`() {
        // The framework path applies the margin itself, so it is offered there.
        assertEquals(OptionAvailability.AVAILABLE, MarginPolicy.availabilityFor(MarginPath.ANDROID_PRINT_ATTRIBUTES))
        // IPP can carry it but nothing sends it yet: a control that changes nothing is not offered.
        assertEquals(OptionAvailability.UNKNOWN, MarginPolicy.availabilityFor(MarginPath.IPP))
        // The byte paths have no attribute channel at all, so they are refused with a reason attached.
        assertEquals(OptionAvailability.UNSUPPORTED, MarginPolicy.availabilityFor(MarginPath.BYTES_ONLY))
        assertTrue(MarginPolicy.noteFor(MarginPath.BYTES_ONLY).isNotBlank())
        assertTrue(MarginPolicy.noteForEn(MarginPath.BYTES_ONLY).isNotBlank())
        assertTrue(MarginPolicy.noteFor(MarginPath.IPP).isNotBlank())
    }
}
