package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.supportedProtocolsOrdered
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 10.2: every transport named in the spec has a path, and no printer is assumed to support all of them. */
class Row10_2TransportMatrixTest {
    private fun dev(raw: Boolean = false, ipp: Boolean = false, lpd: Boolean = false) =
        PrinterDevice(name = "p", ip = "1.1.1.1", rawSupported = raw, ippSupported = ipp, lpdSupported = lpd)

    @Test fun everyTransportNamedBySpecHasItsOwnPathInTheOwnershipMatrix() {
        val names = CopiesOwnership.entries.map { it.name }.toSet()
        // IPP/IPPS, RAW (JetDirect, PJL framing), LPD, USB, Bluetooth and the Android print framework.
        assertTrue(names.containsAll(listOf(
            "IPP_COPIES_ATTRIBUTE", "RAW_FRAMING_REPEAT", "LPD_JOB_REPEAT",
            "USB_FRAMING_REPEAT", "BLUETOOTH_FRAMING_REPEAT", "FRAMEWORK_SPOOLER"
        )))
        assertTrue(names.contains("NONE"))
    }

    @Test fun aPrinterIsOnlyOfferedWhatItReportedAndNeverEveryProtocol() {
        assertEquals(emptyList<PrinterProtocol>(), dev().supportedProtocolsOrdered())
        assertEquals(listOf(PrinterProtocol.IPP), dev(ipp = true).supportedProtocolsOrdered())
        assertEquals(listOf(PrinterProtocol.RAW), dev(raw = true).supportedProtocolsOrdered())
        assertEquals(listOf(PrinterProtocol.LPD), dev(lpd = true).supportedProtocolsOrdered())
        assertEquals(
            listOf(PrinterProtocol.IPP, PrinterProtocol.RAW, PrinterProtocol.LPD),
            dev(raw = true, ipp = true, lpd = true).supportedProtocolsOrdered()
        )
    }
}
