package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Area C, rows 18.1 and 18.2. Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class AreaCCostRowsTest {

    private fun input(
        paperType: String? = null,
        byType: Map<String, Double> = emptyMap(),
        paper: Double? = null,
        page: Double? = null,
        colour: Double? = null,
        tonerPrice: Double? = null,
        tonerPerPage: Double? = null,
        measured: Boolean = false
    ) = PrintCostEstimator.Input(
        pages = 10, copies = 2, colorPages = 4, sheets = 10,
        paperCostPerSheet = paper, paperType = paperType, paperCostByType = byType,
        pageCost = page, colorSurchargePerPage = colour,
        tonerCostPerPercent = tonerPrice, measuredTonerPercentPerPage = tonerPerPage,
        actualConsumptionMeasured = measured, currency = "EGP"
    )

    @Test
    fun `row 18-1 pages, copies, paper type, colour, page cost and the total all enter the estimate`() {
        val r = PrintCostEstimator.estimate(
            input(paperType = "glossy", byType = mapOf("Glossy" to 0.5), paper = 0.05, page = 0.1, colour = 0.2)
        )!!
        assertEquals(5.0, r.breakdown.getValue("paper"), 1e-9)
        assertEquals(2.0, r.breakdown.getValue("page"), 1e-9)
        assertEquals(1.6, r.breakdown.getValue("color"), 1e-9)
        assertEquals(8.6, r.total, 1e-9)
        assertEquals("EGP", r.currency)
        assertEquals(10, r.sheets)
        assertTrue(r.incomplete.isEmpty())
    }

    @Test
    fun `row 18-1 a paper type with no entry uses the generic price and never another type's price`() {
        val r = PrintCostEstimator.estimate(input(paperType = "Plain", byType = mapOf("Glossy" to 0.5), paper = 0.05))!!
        assertEquals(0.5, r.total, 1e-9)
        assertNull(PrintCostEstimator.estimate(input(paperType = "Plain", byType = mapOf("Glossy" to 0.5))))
    }

    @Test
    fun `row 18-1 toner use enters only with a measured use and a user price`() {
        val r = PrintCostEstimator.estimate(input(tonerPrice = 0.02, tonerPerPage = 0.1))!!
        assertEquals(0.04, r.breakdown.getValue("toner"), 1e-9)
        assertNull(PrintCostEstimator.estimate(input(tonerPrice = 0.02)))
        assertNull(PrintCostEstimator.estimate(input()))
    }

    @Test
    fun `row 18-2 a user entered price is labelled user defined and is not presented as actual`() {
        val r = PrintCostEstimator.estimate(input(paper = 0.05, measured = true))!!
        assertEquals(PrintCostEstimator.Basis.USER_DEFINED, r.basis)
        assertTrue(r.explanation.contains("not a printer-confirmed cost"))
        assertFalse(r.explanation.startsWith("Actual"))
    }

    @Test
    fun `row 18-2 actual needs measured consumption only, an unmeasured toner figure is an estimate`() {
        val measured = PrintCostEstimator.estimate(input(tonerPrice = 0.02, tonerPerPage = 0.1, measured = true))!!
        assertEquals(PrintCostEstimator.Basis.ACTUAL, measured.basis)
        val unmeasured = PrintCostEstimator.estimate(input(tonerPrice = 0.02, tonerPerPage = 0.1, measured = false))!!
        assertEquals(PrintCostEstimator.Basis.ESTIMATED, unmeasured.basis)
        assertTrue(unmeasured.explanation.startsWith("Estimated"))
        val mixed = PrintCostEstimator.estimate(input(paper = 0.05, tonerPrice = 0.02, tonerPerPage = 0.1, measured = true))!!
        assertNotNull(mixed)
        assertTrue(mixed.basis != PrintCostEstimator.Basis.ACTUAL)
    }
}
