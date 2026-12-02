package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Matrix sweep row 2. When the printer never reported duplex, the app must not pick one-sided for
 * it: it sends no sides choice (AUTO) and the device uses its own default. A request for two-sided
 * that cannot be honoured is still told to the user. Plain JUnit, no Android classes.
 * TEST-RED before the fix: the old code returns SIMPLEX.
 */
class DuplexNotReportedTest {

    private fun support(duplex: OptionAvailability) = PrintOptionSupport(
        copies = OptionAvailability.AVAILABLE,
        paperSize = OptionAvailability.AVAILABLE,
        tray = OptionAvailability.AVAILABLE,
        duplex = duplex,
        color = OptionAvailability.AVAILABLE,
        quality = OptionAvailability.AVAILABLE,
        scaling = OptionAvailability.AVAILABLE,
        margins = OptionAvailability.AVAILABLE,
        pageRange = OptionAvailability.AVAILABLE
    )

    private fun payload(duplex: DuplexMode) = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.AUTO,
        duplexMode = duplex,
        margins = "Default"
    )

    @Test
    fun duplex_never_reported_is_sent_as_auto_not_simplex() {
        val plan = enforceCanonicalPayload(
            payload(DuplexMode.AUTO), support(OptionAvailability.UNKNOWN), PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals(DuplexMode.AUTO, plan.payload.duplexMode)
        assertTrue("asking for nothing needs no limitation text", plan.limitations.isEmpty())
    }

    @Test
    fun the_default_simplex_request_is_not_turned_into_a_warning() {
        val plan = enforceCanonicalPayload(
            payload(DuplexMode.SIMPLEX), support(OptionAvailability.UNKNOWN), PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals(DuplexMode.AUTO, plan.payload.duplexMode)
        assertTrue(plan.limitations.isEmpty())
    }

    @Test
    fun a_two_sided_request_that_cannot_be_honoured_is_still_reported() {
        val plan = enforceCanonicalPayload(
            payload(DuplexMode.DUPLEX_LONG), support(OptionAvailability.UNKNOWN), PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals(DuplexMode.AUTO, plan.payload.duplexMode)
        assertEquals(1, plan.limitations.size)
    }

    @Test
    fun a_printer_that_reported_duplex_keeps_the_request() {
        val plan = enforceCanonicalPayload(
            payload(DuplexMode.DUPLEX_SHORT), support(OptionAvailability.AVAILABLE), PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals(DuplexMode.DUPLEX_SHORT, plan.payload.duplexMode)
    }
}
