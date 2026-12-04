package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §31.12: consumable data is tied to the exact model and the installed options, and compatibility
 * is never assumed.
 *
 * The yield figure is withheld when the printer's reported installed options differ from the ones the
 * figure was published for. When only one side names them, nothing is compared and the answer says so:
 * "not checked" is a third state, never a quiet match.
 */
class PrintSupplyForecastAccessoriesTest {

    private val model = "HP LaserJet M404dn"

    private fun snapshot(accessories: List<String>? = null) = PrinterSnapshot(
        printerId = "p1",
        displayName = "Printer p1",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 50)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 20)),
        supportsColor = false,
        supportsDuplex = true,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5,
        accessories = accessories
    )

    private fun assumptions(ratedAccessories: Set<String>?) = PrintSupplyForecast.Assumptions(
        ratedYieldPages = 500,
        ratedYieldModel = model,
        trayCapacitySheets = 500,
        ratedAccessories = ratedAccessories
    )

    private fun forecast(
        accessories: List<String>? = null,
        ratedAccessories: Set<String>? = null,
        pages: Int = 50
    ) = PrintSupplyForecast.forecast(
        needs = JobNeeds(pages = pages),
        snapshot = snapshot(accessories),
        printerModel = model,
        assumptions = assumptions(ratedAccessories)
    )

    @Test
    fun `the same installed options keep the figure`() {
        val result = forecast(listOf("Duplex Unit"), setOf("Duplex Unit"))
        assertEquals(PrintSupplyForecast.AccessoriesCheck.MATCH, result.accessoriesCheck)
        assertEquals(100, result.supplies.single().estimatedPagesRemaining)
        assertEquals(PrintSupplyForecast.Verdict.ENOUGH, result.supplies.single().verdict)
    }

    @Test
    fun `case and spacing in option names do not change the comparison`() {
        val result = forecast(listOf("  duplex unit "), setOf("Duplex Unit"))
        assertEquals(PrintSupplyForecast.AccessoriesCheck.MATCH, result.accessoriesCheck)
        assertEquals(100, result.supplies.single().estimatedPagesRemaining)
    }

    @Test
    fun `different installed options withhold the figure`() {
        val result = forecast(listOf("Finisher"), setOf("Duplex Unit"))
        assertEquals(PrintSupplyForecast.AccessoriesCheck.MISMATCH, result.accessoriesCheck)
        val black = result.supplies.single()
        assertNull(black.estimatedPagesRemaining)
        assertEquals(FactConfidence.UNKNOWN, black.confidence)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, black.verdict)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, result.verdict)
        assertTrue(result.warnings.none { it.code == "SUPPLY_MAY_NOT_LAST_K" })
        // The reported level is telemetry and survives: only the estimate is withheld.
        assertEquals(20, black.reportedPercent)
    }

    @Test
    fun `one extra reported option is a mismatch, not a match`() {
        val result = forecast(listOf("Duplex Unit", "Finisher"), setOf("Duplex Unit"))
        assertEquals(PrintSupplyForecast.AccessoriesCheck.MISMATCH, result.accessoriesCheck)
        assertNull(result.supplies.single().estimatedPagesRemaining)
    }

    @Test
    fun `options named by the figure but not reported by the printer are not checked`() {
        val result = forecast(accessories = null, ratedAccessories = setOf("Duplex Unit"))
        assertEquals(PrintSupplyForecast.AccessoriesCheck.NOT_CHECKED, result.accessoriesCheck)
        // Not checked is not a mismatch: the model matched, so the figure still applies.
        assertEquals(100, result.supplies.single().estimatedPagesRemaining)
    }

    @Test
    fun `options reported by the printer but not named by the figure are not checked`() {
        val result = forecast(accessories = listOf("Duplex Unit"), ratedAccessories = null)
        assertEquals(PrintSupplyForecast.AccessoriesCheck.NOT_CHECKED, result.accessoriesCheck)
        assertEquals(100, result.supplies.single().estimatedPagesRemaining)
    }

    @Test
    fun `an empty option list is not checked either`() {
        val result = forecast(accessories = emptyList(), ratedAccessories = emptySet())
        assertEquals(PrintSupplyForecast.AccessoriesCheck.NOT_CHECKED, result.accessoriesCheck)
    }

    @Test
    fun `not checked and matched never read the same to the user`() {
        val matched = forecast(listOf("Duplex Unit"), setOf("Duplex Unit"))
        val notChecked = forecast(accessories = null, ratedAccessories = setOf("Duplex Unit"))
        val mismatch = forecast(listOf("Finisher"), setOf("Duplex Unit"))
        assertNotEquals(matched.assumptions, notChecked.assumptions)
        assertNotEquals(matched.assumptions, mismatch.assumptions)
        assertNotEquals(notChecked.assumptions, mismatch.assumptions)
    }
}
