package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.resolveAutoProtocol
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 10.1: the engine picks the protocol from what this printer reported, and never invents one. The
 * choice is a property of the printer row, so the test drives the two functions the flow controller
 * uses instead of a device.
 */
class Row10_1ProtocolSelectionTest {

    private fun printer(raw: Boolean = false, ipp: Boolean = false, lpd: Boolean = false) =
        PrinterDevice(name = "p", ip = "10.0.0.5", rawSupported = raw, ippSupported = ipp, lpdSupported = lpd)

    @Test
    fun theChoiceFollowsWhatThePrinterReported() {
        assertEquals(PrinterProtocol.IPP, printer(ipp = true).resolveAutoProtocol())
        assertEquals(PrinterProtocol.RAW, printer(raw = true).resolveAutoProtocol())
        assertEquals(PrinterProtocol.LPD, printer(lpd = true).resolveAutoProtocol())
    }

    @Test
    fun ippComesFirstWhenSeveralAreReported() {
        assertEquals(PrinterProtocol.IPP, printer(ipp = true, raw = true, lpd = true).resolveAutoProtocol())
        assertEquals(PrinterProtocol.RAW, printer(raw = true, lpd = true).resolveAutoProtocol())
    }

    @Test
    fun aPrinterThatReportedNothingGetsNoProtocolInsteadOfADefault() {
        assertEquals(PrinterProtocol.AUTO, printer().resolveAutoProtocol())
    }

    @Test
    fun aRequestedProtocolThePrinterCannotDoFallsBackToWhatItCan() {
        assertEquals(PrinterProtocol.IPP, printer(ipp = true).resolveRequestedProtocol(PrinterProtocol.LPD))
        assertEquals(PrinterProtocol.RAW, printer(raw = true).resolveRequestedProtocol(PrinterProtocol.AUTO))
        assertEquals(PrinterProtocol.AUTO, printer().resolveRequestedProtocol(PrinterProtocol.IPP))
    }
}
