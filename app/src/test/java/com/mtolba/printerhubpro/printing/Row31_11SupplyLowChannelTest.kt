package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 31.11: a low supply produces SUPPLY_LOW with the channel as a param, and that warning survives revalidation as a
 * material warning rather than being cleared by acknowledging another printer's warning.
 *
 * At mirror head 6794b09 the K channel's warning was proven (SupplyLowLineTest, PrintDecisionEngineTest)
 * and PrintDecisionRevalidationLoopTest proved that a SUPPLY_LOW on channel black on the same printer still re-asks
 * when a different warning of that printer was acknowledged. What neither covered is the second half of
 * the sentence: an acknowledgement made for another printer. That is the case the printer-scoped
 * ShownWarning exists for, and it was unproven.
 */
class Row31_11SupplyLowChannelTest {

    private fun printer(supplies: List<ReportedSupply>) = PrinterSnapshot(
        printerId = "p1",
        displayName = "Printer 1",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(
            ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60, true, "SNMP", 5)
        ),
        supplies = supplies,
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = 0,
        stateSource = "SNMP prtMarkerSupplies",
        capabilitySource = "IPP get-printer-attributes",
        snapshotAgeSeconds = 5
    )

    private fun lowCyanDecision() = PrintDecisionEngine.decide(
        JobNeeds(pages = 4, colorContent = true),
        listOf(printer(listOf(ReportedSupply("C", SupplyKind.TONER, 4, "SNMP prtMarkerSupplies", 5))))
    )

    /**
     * Fails at the supply warning in PrintDecisionEngine.supplyWarnings (PrintDecisionEngine.kt:621-628)
     * if the warning stops carrying the channel: a SUPPLY_LOW with no channel param, or the wrong channel in it,
     * leaves the user unable to tell which consumable is low.
     */
    @Test
    fun `a low colour supply warns under its own channel code`() {
        val decision = lowCyanDecision()
        val warning = decision.warnings.firstOrNull { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "C" }
        assertNotNull("expected SUPPLY_LOW on channel C in ${decision.warnings.map { it.code to it.params }}", warning)
        assertTrue(warning!!.textAr.contains("4%"))
        assertEquals("SNMP prtMarkerSupplies", warning.source)
        assertTrue(
            "no other channel may be reported low",
            decision.warnings.none { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "K" }
        )
    }

    /**
     * The acknowledgement was made for p2's warning of the same code. It says nothing about p1, so p1's
     * low cyan must still be shown as a change the user has to see.
     *
     * Fails at the printer filter in PrintDecisionRevalidation.fromUi
     * (PrintDecisionRevalidation.kt:105-107) if acknowledgements stop being scoped to their printer: the
     * code would then be treated as already known and the low supply would be cleared silently.
     */
    @Test
    fun `acknowledging another printer's supply warning does not clear this one`() {
        val fresh = lowCyanDecision()
        val previous = PrintDecisionRevalidation.fromUi(
            printerId = "p1",
            printerName = "Printer 1",
            trayId = "t1",
            trayName = "Tray 1",
            duplex = false,
            color = true,
            shownWarnings = listOf(PrintDecisionRevalidation.ShownWarning("p2", "SUPPLY_LOW"))
        )

        val result = PrintDecisionRevalidation.compare(previous, fresh)

        assertTrue(
            "p1's low cyan must be shown again: ${result.changes.map { it.code }}",
            result.changes.any { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "C" }
        )
        assertTrue(result.mustReaskUser)
    }
}
