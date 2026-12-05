package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Matrix rows 6 and 7, option B. Scaling off IPP and margins are options the app does not drive
 * through this path, so nothing was read about them: UNKNOWN, not UNSUPPORTED. Both were already
 * unselectable, so nothing changes for the user. Copies stay LIMITED on purpose: that describes
 * what the app does (it sends the job N times), not what the printer reported.
 * 6.20: scaling on IPP is no longer a constant either - it follows what the printer reported.
 * TEST-RED before the change (UNSUPPORTED today). Plain JUnit; unbuilt.
 */
class AppOwnedOptionsUnknownTest {

    private fun printer() = PrinterDevice(
        name = "p",
        ip = "192.0.2.10",
        rawSupported = true,
        ippSupported = true,
        lpdSupported = true
    )

    @Test
    fun margins_are_unknown_not_unsupported() {
        for (protocol in listOf(PrinterProtocol.RAW, PrinterProtocol.IPP, PrinterProtocol.LPD)) {
            val s = resolvePrintOptionSupport(printer(), protocol, false)
            assertEquals("margins on $protocol", OptionAvailability.UNKNOWN, s.margins)
        }
    }

    @Test
    fun scaling_off_ipp_is_unknown_not_unsupported() {
        for (protocol in listOf(PrinterProtocol.RAW, PrinterProtocol.LPD)) {
            val s = resolvePrintOptionSupport(printer(), protocol, false)
            assertEquals("scaling on $protocol", OptionAvailability.UNKNOWN, s.scaling)
        }
    }

    @Test
    fun scaling_on_ipp_follows_what_the_printer_reported() {
        // 6.20: a printer that said nothing about print-scaling-supported has nothing to offer, so
        // the option is unknown - not the constant LIMITED it used to be. This value is what gates
        // the picker on the setup screen, and the screen now offers only the reported modes.
        assertEquals(
            "ipp, nothing reported",
            OptionAvailability.UNKNOWN,
            resolvePrintOptionSupport(printer(), PrinterProtocol.IPP, false).scaling
        )
        // The printer reported fit: the picker exists and lists fit alone.
        val reporting = printer().copy(capabilitiesJson = """{"ippScalingsSupported":["fit"]}""")
        assertEquals(
            "ipp, fit reported",
            OptionAvailability.LIMITED,
            resolvePrintOptionSupport(reporting, PrinterProtocol.IPP, false).scaling
        )
        // Copies stay LIMITED on purpose: that describes what the app does (it sends the job N
        // times), not what the printer reported.
        assertEquals(
            OptionAvailability.LIMITED,
            resolvePrintOptionSupport(printer(), PrinterProtocol.RAW, false).copies
        )
    }
}
