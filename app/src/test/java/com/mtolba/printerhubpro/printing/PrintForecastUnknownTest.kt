package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

class PrintForecastUnknownTest {
    private val assumptions = PrintSupplyForecast.Assumptions(
        ratedYieldPages = 1000, ratedYieldModel = "exact-model", trayCapacitySheets = 200
    )
    private val tray = ReportedTray("one", "Tray 1", levelPercent = 100)
    private val black = ReportedSupply("K", levelPercent = 100)

    private fun forecast(supplies: List<ReportedSupply> = listOf(black),
        trays: List<ReportedTray> = listOf(tray), chosen: String? = "one") = PrintSupplyForecast.forecast(
        JobNeeds(pages = 10, colorContent = true),
        PrinterSnapshot("p", "Printer", supplies = supplies, trays = trays),
        "exact-model", chosen, assumptions
    )

    @Test fun `one known adequate supply does not hide another required unknown supply`() {
        val result = forecast(supplies = listOf(black, ReportedSupply("C", levelPercent = null)))
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, result.verdict)
        assertEquals(PrintSupplyForecast.Verdict.ENOUGH, result.supplies[0].verdict)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, result.supplies[1].verdict)
    }

    @Test fun `unknown paper keeps the combined estimate unknown`() {
        val result = forecast(trays = listOf(tray.copy(levelPercent = null)))
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, result.verdict)
        assertNull(result.paper.estimatedSheetsRemaining)
    }

    @Test fun `a missing selected tray never borrows the first trays estimate`() {
        val result = forecast(chosen = "removed")
        assertNull(result.paper.trayId)
        assertNull(result.paper.estimatedSheetsRemaining)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, result.verdict)
    }

    @Test fun `several unselected trays have no single paper estimate`() {
        val result = forecast(trays = listOf(tray, tray.copy(id = "two")), chosen = null)
        assertNull(result.paper.trayId)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, result.paper.verdict)
    }

    @Test fun `a known shortage takes precedence over unknown resources`() {
        val result = forecast(supplies = listOf(black.copy(levelPercent = 0),
            ReportedSupply("C", levelPercent = null)))
        assertEquals(PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH, result.verdict)
    }

    @Test fun `all required known adequate estimates can still say enough`() {
        assertEquals(PrintSupplyForecast.Verdict.ENOUGH, forecast().verdict)
    }
}
