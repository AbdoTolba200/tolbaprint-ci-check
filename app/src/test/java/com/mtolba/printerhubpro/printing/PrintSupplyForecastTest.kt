package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §31.2: consumption is estimated from a rated figure for a named model, and when that figure
 * does not apply the answer is unknown rather than invented.
 */
class PrintSupplyForecastTest {

    private fun snapshot(
        supplies: List<ReportedSupply> = listOf(ReportedSupply("K", SupplyKind.TONER, 20)),
        trays: List<ReportedTray> = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 50))
    ) = PrinterSnapshot(
        printerId = "p1",
        displayName = "Printer p1",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = trays,
        supplies = supplies,
        supportsColor = true,
        supportsDuplex = true,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private val model = "HP LaserJet M404dn"
    private val rated = PrintSupplyForecast.Assumptions(
        ratedYieldPages = 500,
        ratedYieldModel = model,
        trayCapacitySheets = 500
    )

    @Test
    fun `a mono job with enough toner is reported as enough and as an estimate`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 50),
            snapshot = snapshot(),
            printerModel = model,
            assumptions = rated
        )
        val black = forecast.supplies.single()
        assertEquals(100, black.estimatedPagesRemaining)
        assertEquals(PrintSupplyForecast.Verdict.ENOUGH, black.verdict)
        assertEquals(FactConfidence.ESTIMATED, black.confidence)
    }

    @Test
    fun `a mono job larger than the estimate warns before the user sends it`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 200),
            snapshot = snapshot(),
            printerModel = model,
            assumptions = rated
        )
        assertEquals(PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH, forecast.supplies.single().verdict)
        assertTrue(forecast.warnings.any { it.code == "SUPPLY_MAY_NOT_LAST_K" })
        assertEquals(PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH, forecast.verdict)
    }

    @Test
    fun `an unknown printer model means no estimate at all`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 50),
            snapshot = snapshot(),
            printerModel = null,
            assumptions = rated
        )
        val black = forecast.supplies.single()
        assertNull(black.estimatedPagesRemaining)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, black.verdict)
        assertEquals(FactConfidence.UNKNOWN, black.confidence)
    }

    @Test
    fun `a figure published for a different model is not used`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 50),
            snapshot = snapshot(),
            printerModel = "HP LaserJet M404dw",
            assumptions = rated
        )
        assertNull(forecast.supplies.single().estimatedPagesRemaining)
        assertTrue(forecast.assumptions.any { it.contains("لا يوجد رقم عائد موثوق") })
    }

    @Test
    fun `without a rated yield there is no estimate`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 50),
            snapshot = snapshot(),
            printerModel = model,
            assumptions = PrintSupplyForecast.Assumptions(ratedYieldPages = null, ratedYieldModel = model)
        )
        assertNull(forecast.supplies.single().estimatedPagesRemaining)
    }

    @Test
    fun `an unreported supply level is unknown and says so`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 10),
            snapshot = snapshot(supplies = listOf(ReportedSupply("K", SupplyKind.TONER, null))),
            printerModel = model,
            assumptions = rated
        )
        assertNull(forecast.supplies.single().reportedPercent)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, forecast.supplies.single().verdict)
        assertTrue(forecast.warnings.any { it.code == "SUPPLY_UNREPORTED_K" })
    }

    @Test
    fun `an unknown page count is never guessed`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = null),
            snapshot = snapshot(),
            printerModel = model,
            assumptions = rated
        )
        assertNull(forecast.pagesToPrint)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, forecast.verdict)
    }

    @Test
    fun `a colour channel that may not last is flagged for a colour job`() {
        val supplies = listOf(
            ReportedSupply("K", SupplyKind.TONER, 80),
            ReportedSupply("C", SupplyKind.TONER, 2)
        )
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 100, colorContent = true),
            snapshot = snapshot(supplies = supplies),
            printerModel = model,
            assumptions = rated
        )
        val cyan = forecast.supplies.first { it.channel == "C" }
        assertEquals(PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH, cyan.verdict)
        assertEquals(PrintSupplyForecast.Verdict.ENOUGH, forecast.supplies.first { it.channel == "K" }.verdict)
    }

    @Test
    fun `the monochrome suggestion needs the user policy`() {
        val supplies = listOf(
            ReportedSupply("K", SupplyKind.TONER, 80),
            ReportedSupply("C", SupplyKind.TONER, 2)
        )
        val blocked = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 100, colorContent = true),
            snapshot = snapshot(supplies = supplies),
            printerModel = model,
            assumptions = rated
        )
        assertNull(blocked.monochromeSuggestion)

        val allowed = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 100, colorContent = true),
            snapshot = snapshot(supplies = supplies),
            printerModel = model,
            assumptions = rated.copy(allowMonochromeFallback = true)
        )
        assertEquals("MONO_FALLBACK", allowed.monochromeSuggestion?.code)
    }

    @Test
    fun `a mono job never suggests monochrome`() {
        val supplies = listOf(
            ReportedSupply("K", SupplyKind.TONER, 80),
            ReportedSupply("C", SupplyKind.TONER, 2)
        )
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 100, colorContent = false),
            snapshot = snapshot(supplies = supplies),
            printerModel = model,
            assumptions = rated.copy(allowMonochromeFallback = true)
        )
        assertNull(forecast.monochromeSuggestion)
    }

    @Test
    fun `paper is estimated from the tray level and the tray capacity`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 100),
            snapshot = snapshot(),
            printerModel = model,
            chosenTrayId = "t1",
            assumptions = rated
        )
        assertEquals(250, forecast.paper.estimatedSheetsRemaining)
        assertEquals(PrintSupplyForecast.Verdict.ENOUGH, forecast.paper.verdict)
    }

    @Test
    fun `paper without a known capacity stays unknown`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 100),
            snapshot = snapshot(),
            printerModel = model,
            chosenTrayId = "t1",
            assumptions = PrintSupplyForecast.Assumptions(ratedYieldPages = 500, ratedYieldModel = model)
        )
        assertNull(forecast.paper.estimatedSheetsRemaining)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, forecast.paper.verdict)
    }

    @Test
    fun `no trays means no paper estimate`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 10),
            snapshot = snapshot(trays = emptyList()),
            printerModel = model,
            assumptions = rated
        )
        assertNull(forecast.paper.trayId)
        assertEquals(PrintSupplyForecast.Verdict.UNKNOWN, forecast.paper.verdict)
    }

    @Test
    fun `nothing here is ever reported as measured`() {
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 10),
            snapshot = snapshot(),
            printerModel = model,
            assumptions = rated
        )
        forecast.supplies.forEach {
            assertFalse(it.confidence == FactConfidence.CONFIRMED)
            assertFalse(it.confidence == FactConfidence.REPORTED)
        }
        assertFalse(forecast.paper.confidence == FactConfidence.CONFIRMED)
    }

    @Test
    fun `a non ink consumable is still counted as needed`() {
        val supplies = listOf(
            ReportedSupply("K", SupplyKind.TONER, 90),
            ReportedSupply("Drum", SupplyKind.DRUM, 1)
        )
        val forecast = PrintSupplyForecast.forecast(
            needs = JobNeeds(pages = 200),
            snapshot = snapshot(supplies = supplies),
            printerModel = model,
            assumptions = rated
        )
        assertEquals(PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH, forecast.supplies.first { it.channel == "Drum" }.verdict)
    }
}
