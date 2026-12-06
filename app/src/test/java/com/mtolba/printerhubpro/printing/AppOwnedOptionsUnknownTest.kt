package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Matrix rows 6 and 7, option B. Scaling is an option the app does not drive through this path unless
 * the printer reported something, so nothing read means UNKNOWN, not UNSUPPORTED. Copies stay LIMITED on
 * purpose: that describes what the app does (it sends the job N times), not what the printer reported.
 * 6.20: scaling on IPP is no longer a constant either - it follows what the printer reported.
 *
 * Margins used to be pinned here as UNKNOWN on every path. That clause is gone with 34.26: the app now
 * sends a margin on IPP and applies one on the framework path, and where a path cannot carry one the
 * answer is UNSUPPORTED with the reason attached, because the limitation belongs to RAW/LPD/USB/Bluetooth
 * rather than to a gap in this app. The mapping is proved in Row34_26MarginResolveTest, so the case was
 * deleted rather than retitled - a retitled case would have kept asserting a contract nothing requires.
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
