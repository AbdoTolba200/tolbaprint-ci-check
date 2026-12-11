package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 38.17: selecting a printer is a real transition, not a selection painted onto the screen.
 *
 * The witness drives the live road: buildCanonicalPrintPlan, the function the submit path calls with the
 * printer the person chose. Two printers that differ in one fact - whether they have an IPP endpoint -
 * must produce two different plans, and each plan must name the printer it was built from and say what
 * decided its protocol. A selection that never reaches the plan (a constant, a stale printer, a flag the
 * screen remembers) fails the first assertion; a plan that resolves without looking at the printer fails
 * the protocol pair.
 *
 * What this does NOT prove, and the old witness had it: clearing the selection. The Kotlin witness that
 * went with the framework print path asserted that selecting null moved the state back out. A canonical
 * plan is always built for a printer, so there is no plan-form statement of "no printer selected" - that
 * half of the row is witnessed where the selection lives, in the screen's own state, and this test does
 * not claim it. Nor does it prove a job was sent: that is the second clause of the row and it needs a
 * printer, not a plan.
 */
class Row38_17SelectionDrivesThePlanTest {

    private fun printer(name: String, ip: String, ippEndpoint: Boolean) = PrinterDevice(
        name = name,
        ip = ip,
        rawSupported = true,
        ippSupported = ippEndpoint,
        lpdSupported = false,
        endpointClassification = "ReachableButUnconfirmed",
        capabilityTruth = "UNKNOWN"
    )

    private fun payload() = PrintPayload(
        protocol = PrinterProtocol.AUTO,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "Normal",
        pageRange = "All"
    )

    private fun planFor(printer: PrinterDevice) = buildCanonicalPrintPlan(
        printer = printer,
        selectedProtocol = PrinterProtocol.AUTO,
        requestedPayload = payload(),
        executionPath = PrintExecutionPath.DIRECT_BACKEND,
        sourceUris = emptyList(),
        selectedPages = emptySet(),
        totalPages = 0,
        pageRangeText = "All",
        requestId = "UI_PRINT-1700003817000-38170001"
    )

    @Test
    fun `the plan follows the printer that was selected`() {
        val withIpp = printer("Ipp One", "192.0.2.11", ippEndpoint = true)
        val withoutIpp = printer("Raw Only", "192.0.2.12", ippEndpoint = false)

        val ippPlan = planFor(withIpp)
        val rawPlan = planFor(withoutIpp)

        assertEquals("the plan must name the printer it was built from", withIpp.id, ippPlan.printerId)
        assertEquals("the plan must name the printer it was built from", withoutIpp.id, rawPlan.printerId)

        assertEquals(
            "a printer with an IPP endpoint resolves to IPP on AUTO",
            PrinterProtocol.IPP,
            ippPlan.selectedProtocol
        )
        assertEquals(
            "a printer with no IPP endpoint resolves to RAW on AUTO",
            PrinterProtocol.RAW,
            rawPlan.selectedProtocol
        )
        assertNotEquals(
            "two printers that differ must not produce the same protocol - a painted-on selection would",
            ippPlan.selectedProtocol,
            rawPlan.selectedProtocol
        )
    }

    @Test
    fun `the plan says what the selection decided`() {
        val withIpp = printer("Ipp One", "192.0.2.11", ippEndpoint = true)
        val withoutIpp = printer("Raw Only", "192.0.2.12", ippEndpoint = false)

        val ippPlan = planFor(withIpp)
        val rawPlan = planFor(withoutIpp)

        assertTrue(
            "an AUTO plan must say which protocol it chose: ${ippPlan.warnings}",
            ippPlan.warnings.any { it.contains(ippPlan.selectedProtocol.label) }
        )
        assertTrue(
            "an AUTO plan must say which protocol it chose: ${rawPlan.warnings}",
            rawPlan.warnings.any { it.contains(rawPlan.selectedProtocol.label) }
        )
    }
}
