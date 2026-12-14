package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 34.26: what a margin can honestly be on each path.
 *
 * The rule this file holds: only a value bounded by what the printer advertised may be called the
 * printer's, a clamped value keeps both numbers, the Android path is the app's own choice and can
 * never be PRINTER_ADVERTISED, and the byte-only paths carry nothing at all.
 */
class MarginPolicyTest {

    @Test
    fun `an ipp margin the printer advertised it can print is bounded by the printer`() {
        val choice = MarginPolicy.resolveIpp(
            requestedHundredths = 1000,
            advertised = MarginValues.everywhere(listOf(500, 1000))
        )

        assertEquals(10, choice.appliedMm)
        assertEquals(1000, choice.appliedHundredths)
        assertEquals(MarginLimitSource.PRINTER_ADVERTISED, choice.limitSource)
        assertFalse(choice.clamped)
        assertEquals("", choice.noteAr)
    }

    @Test
    fun `an ipp margin below what the printer advertised is clamped and shows both numbers`() {
        val choice = MarginPolicy.resolveIpp(
            requestedHundredths = 200,
            advertised = MarginValues.everywhere(listOf(500, 1000))
        )

        assertEquals(2, choice.requestedMm)
        assertEquals(5, choice.appliedMm)
        assertEquals(MarginLimitSource.PRINTER_ADVERTISED, choice.limitSource)
        assertTrue(choice.clamped)
        // The user must see which of the two they got, not the number they typed echoed back.
        assertTrue(choice.noteAr.contains("5"))
        assertTrue(choice.noteAr.contains("2"))
    }

    @Test
    fun `an ipp margin with nothing advertised is the apps own choice`() {
        val choice = MarginPolicy.resolveIpp(requestedHundredths = 1000, advertised = null)

        assertEquals(10, choice.appliedMm)
        assertEquals(MarginLimitSource.APP_CHOSEN, choice.limitSource)
        assertFalse(choice.clamped)

        // A printer that advertised nothing on every edge has not constrained the value either: the
        // app's own choice stands, and it is never called the printer's word.
        assertEquals(
            MarginLimitSource.APP_CHOSEN,
            MarginPolicy.resolveIpp(1000, MarginValues(top = listOf(500), bottom = emptyList(), left = listOf(500), right = listOf(500))).limitSource
        )
    }

    @Test
    fun `the android path has no advertised limit`() {
        for (requested in listOf(0, 1, 5, 10, 50)) {
            val choice = MarginPolicy.resolveAndroid(requested)
            assertNotEquals(
                "Android margins are applied by the framework; nothing is advertised",
                MarginLimitSource.PRINTER_ADVERTISED,
                choice.limitSource
            )
            assertEquals(MarginLimitSource.APP_CHOSEN, choice.limitSource)
            assertEquals(requested, choice.appliedMm)
        }
    }

    @Test
    fun `the byte only paths carry no margin and say why`() {
        val choice = MarginPolicy.resolveBytesOnly(requestedMm = 10)

        assertEquals(0, choice.appliedMm)
        assertEquals(MarginLimitSource.PATH_CANNOT_CARRY, choice.limitSource)
        assertEquals(MarginPolicy.NOT_AVAILABLE_NOTE, choice.noteAr)

        // The finding is about the path, not about this app: every byte-only protocol lands here.
        assertEquals(MarginPath.BYTES_ONLY, MarginPolicy.pathFor(PrinterProtocol.RAW))
        assertEquals(MarginPath.BYTES_ONLY, MarginPolicy.pathFor(PrinterProtocol.LPD))
        assertEquals(MarginPath.BYTES_ONLY, MarginPolicy.pathFor(PrinterProtocol.AUTO))
        assertEquals(MarginPath.IPP, MarginPolicy.pathFor(PrinterProtocol.IPP))
        assertEquals(MarginPolicy.NOT_AVAILABLE_NOTE, MarginPolicy.noteFor(MarginPath.BYTES_ONLY))
    }

    @Test
    fun `a negative request is floored at zero rather than passed on`() {
        assertEquals(0, MarginPolicy.resolveAndroid(-4).appliedMm)
        assertEquals(0, MarginPolicy.resolveIpp(-4, MarginValues.everywhere(listOf(500))).requestedMm)
        assertEquals(0, MarginPolicy.resolveBytesOnly(-4).requestedMm)
    }
}
