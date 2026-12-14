package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.19: «لا تضع قيمًا ثابتة لمستويات الحبر والورق والقدرات.»
 *
 * A rule about how the code is written, witnessed the only way a rule like that can be: by its behaviour.
 * A printer that reported nothing must produce no number anywhere - not a plausible default level, not an
 * assumed tray level, not a capability it never mentioned. If someone ever fills a gap with a constant,
 * this reds on the number that appeared rather than on a grep for the constant.
 */
class Row1_19NoInventedLevelsTest {

    @Test
    fun aPrinterThatReportedNoLevelsProducesNoNumbers() {
        val result = PrintSupplyForecast.forecast(
            JobNeeds(pages = 10, colorContent = true),
            // Nothing reported: no supplies, and a tray whose level nobody stated.
            PrinterSnapshot(
                "p",
                "Printer",
                supplies = emptyList(),
                trays = listOf(ReportedTray("one", "Tray 1", levelPercent = null))
            ),
            printerModel = "exact-model",
            chosenTrayId = "one",
            assumptions = PrintSupplyForecast.Assumptions(
                ratedYieldPages = 1000,
                ratedYieldModel = "exact-model",
                trayCapacitySheets = 200
            )
        )

        assertTrue("no supply was reported, so none may be forecast", result.supplies.isEmpty())
        assertEquals(
            "a tray whose level nobody stated is unknown",
            PrintSupplyForecast.Verdict.UNKNOWN,
            result.paper.verdict
        )
        assertNull(
            "a tray whose level nobody stated has no remaining sheets, not a default",
            result.paper.estimatedSheetsRemaining
        )
        assertEquals(
            "and the whole estimate is unknown rather than guessed",
            PrintSupplyForecast.Verdict.UNKNOWN,
            result.verdict
        )
    }

    @Test
    fun aSupplyThePrinterNeverReportedIsUnknownRatherThanFull() {
        val result = PrintSupplyForecast.forecast(
            JobNeeds(pages = 10, colorContent = false),
            PrinterSnapshot(
                "p",
                "Printer",
                supplies = listOf(ReportedSupply("K", levelPercent = null)),
                trays = emptyList()
            ),
            printerModel = "exact-model",
            chosenTrayId = null,
            assumptions = PrintSupplyForecast.Assumptions(ratedYieldPages = 1000, ratedYieldModel = "exact-model")
        )

        val black = result.supplies.single()
        assertEquals("an unreported level is unknown, not full", PrintSupplyForecast.Verdict.UNKNOWN, black.verdict)
        assertNull("an unreported level has no percent", black.reportedPercent)
        assertNull("an unreported level has no estimated pages left", black.estimatedPagesRemaining)
        assertEquals(FactConfidence.UNKNOWN, black.confidence)
    }
}
