package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §31.12: consumable data is tied to the exact model, and compatibility is never assumed from a
 * similar model name.
 *
 * The rule these tests pin: a rated yield figure is arithmetic on a published number for one named
 * model. If the printer's reported model is missing, empty, a longer name that contains the rated one,
 * a shorter name the rated one starts with, or a different family, the figure does not apply and the
 * remaining-pages estimate is withheld. The printer's reported level is still shown, because that is
 * telemetry, not an estimate.
 */
class PrintSupplyForecastModelIdentityTest {

    private val ratedModel = "HP LaserJet M404dn"

    private fun snapshot(supplies: List<ReportedSupply> = listOf(ReportedSupply("K", SupplyKind.TONER, 20))) =
        PrinterSnapshot(
            printerId = "p1",
            displayName = "Printer p1",
            protocol = "IPP",
            reachable = true,
            operationalState = "IDLE",
            trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 50)),
            supplies = supplies,
            supportsColor = false,
            supportsDuplex = true,
            stateSource = "ipp",
            capabilitySource = "ipp",
            snapshotAgeSeconds = 5
        )

    private val rated = PrintSupplyForecast.Assumptions(
        ratedYieldPages = 500,
        ratedYieldModel = ratedModel,
        trayCapacitySheets = 500
    )

    private fun forecastFor(printerModel: String?, pages: Int = 50) = PrintSupplyForecast.forecast(
        needs = JobNeeds(pages = pages),
        snapshot = snapshot(),
        printerModel = printerModel,
        assumptions = rated
    )

    @Test
    fun `a shorter model name that the rated name starts with is not the same model`() {
        val forecast = forecastFor("HP LaserJet M404d")
        val black = forecast.supplies.single()
        assertNull(black.estimatedPagesRemaining)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, black.verdict)
        assertEquals(FactConfidence.UNKNOWN, black.confidence)
    }

    @Test
    fun `a longer model name that contains the rated one is not the same model`() {
        val forecast = forecastFor("HP Color LaserJet M404dn")
        val black = forecast.supplies.single()
        assertNull(black.estimatedPagesRemaining)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, black.verdict)
    }

    @Test
    fun `the same model name in another case and with surrounding spaces is the same model`() {
        val black = forecastFor("  hp laserjet M404DN ").supplies.single()
        assertEquals(100, black.estimatedPagesRemaining)
        assertEquals(FactConfidence.ESTIMATED, black.confidence)
        assertEquals(PrintSupplyForecast.Verdict.ENOUGH, black.verdict)
    }

    @Test
    fun `an empty reported model is not a match`() {
        val black = forecastFor("   ").supplies.single()
        assertNull(black.estimatedPagesRemaining)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, black.verdict)
    }

    @Test
    fun `a rated yield with no model attached is never used`() {
        val black = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 50),
            snapshot = snapshot(),
            printerModel = ratedModel,
            assumptions = rated.copy(ratedYieldModel = null)
        ).supplies.single()
        assertNull(black.estimatedPagesRemaining)
        assertEquals(FactConfidence.UNKNOWN, black.confidence)
    }

    @Test
    fun `a figure for another model never turns into an enough verdict`() {
        // 200 pages against a 500 page rated yield at 20 percent would look like 100 pages left and
        // therefore "not enough". With the figure withheld there is no estimate at all, and the honest
        // answer for the whole job is UNKNOWN, not ENOUGH and not MAY_NOT_BE_ENOUGH.
        val forecast = forecastFor("HP LaserJet M404d", pages = 200)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, forecast.verdict)
        assertTrue(forecast.warnings.none { it.code == "SUPPLY_MAY_NOT_LAST_K" })
    }

    @Test
    fun `the reported level is still shown when the estimate is withheld`() {
        val black = forecastFor("HP LaserJet M404d").supplies.single()
        assertEquals(20, black.reportedPercent)
        assertEquals(SupplyKind.TONER, black.kind)
        assertNull(black.estimatedPagesRemaining)
    }

    @Test
    fun `paper is estimated from the tray even when the model does not match`() {
        // Paper capacity is a property of the tray the printer reported, not of a cartridge yield
        // figure, so the model check must not withhold it.
        val paper = forecastFor("HP LaserJet M404d").paper
        assertEquals(250, paper.estimatedSheetsRemaining)
        assertEquals(FactConfidence.ESTIMATED, paper.confidence)
    }
}
