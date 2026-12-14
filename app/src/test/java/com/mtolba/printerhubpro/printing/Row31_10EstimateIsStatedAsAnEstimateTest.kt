package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 31.10: «تقدير استهلاك المهمة وفق بيانات الطابعة أو نموذج تقديري موضح الافتراضات والثقة؛ لا تعرض التقدير
 * كقراءة فعلية.»
 *
 * Three things the sentence asks for, one test each: the estimate writes down the assumptions it was built
 * on, it carries a confidence that is never CONFIRMED, and it says in words that it is an estimate rather
 * than a reading. The last one is the one that matters to a person - a number that looks like a measurement
 * is worse than no number.
 */
class Row31_10EstimateIsStatedAsAnEstimateTest {

    private val assumptions = PrintSupplyForecast.Assumptions(
        ratedYieldPages = 1000,
        ratedYieldModel = "exact-model",
        trayCapacitySheets = 200
    )
    private val tray = ReportedTray("one", "Tray 1", levelPercent = 100)

    private fun forecast(
        supplies: List<ReportedSupply> = listOf(ReportedSupply("K", levelPercent = 100)),
        printerModel: String? = "exact-model",
        pages: Int = 10
    ) = PrintSupplyForecast.forecast(
        JobNeeds(pages = pages, colorContent = false),
        PrinterSnapshot("p", "Printer", supplies = supplies, trays = listOf(tray)),
        printerModel,
        "one",
        assumptions
    )

    @Test
    fun theEstimateWritesDownTheAssumptionsItWasBuiltOn() {
        val result = forecast()
        assertTrue(
            "an estimate with no stated assumptions is a number with no provenance: " + result.assumptions,
            result.assumptions.isNotEmpty()
        )
        assertTrue(
            "the pages it was asked about must be one of the assumptions: " + result.assumptions,
            result.assumptions.any { it.contains("الصفحات المطلوبة") }
        )
        assertTrue(
            "the rated yield and the coverage it assumes must be stated: " + result.assumptions,
            result.assumptions.any { it.contains("عائد الخرطوشة") && it.contains("5%") }
        )
    }

    @Test
    fun aPrinterWhoseModelDoesNotMatchTheYieldSaysItAssumedNoNumber() {
        val result = forecast(printerModel = "some-other-model")
        assertTrue(
            "a model with no rated yield must say so rather than borrow another model's figure: " + result.assumptions,
            result.assumptions.any { it.contains("لم أفترض رقمًا") }
        )
        assertTrue(
            "and it must not present the borrowed number as a reading either",
            result.supplies.all { it.confidence != FactConfidence.CONFIRMED }
        )
    }

    @Test
    fun anEstimateNeverCallsItselfAReading() {
        // 1% of a 1000 page yield against a 500 page job: the case where the estimate matters.
        val result = forecast(supplies = listOf(ReportedSupply("K", levelPercent = 1)), pages = 500)
        assertEquals(PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH, result.verdict)

        for (supply in result.supplies) {
            assertFalse(
                "a supply estimate must never be CONFIRMED: " + supply.channel,
                supply.confidence == FactConfidence.CONFIRMED
            )
        }
        val warning = result.warnings.firstOrNull { it.code.startsWith("SUPPLY_MAY_NOT_LAST_") }
        assertTrue("the shortfall must produce a warning", warning != null)
        assertTrue(
            "the warning must say it is an estimate in Arabic: " + warning!!.textAr,
            warning.textAr.contains("تقدير لا قراءة")
        )
        assertTrue(
            "and in English: " + warning.textEn,
            warning.textEn.contains("An estimate, not a reading")
        )
    }
}
