package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintCostEstimatorTest {
    @Test
    fun `no user price produces no fabricated cost`() {
        assertNull(PrintCostEstimator.estimate(PrintCostEstimator.Input(pages = 4, copies = 2)))
    }

    @Test
    fun `user defined paper and color prices are broken down`() {
        val result = PrintCostEstimator.estimate(
            PrintCostEstimator.Input(
                pages = 10,
                copies = 2,
                colorPages = 4,
                // Physical sheets come from the engine (duplex and odd pages). The estimator never
                // derives them from pages x copies, so a test must pass them like a caller does.
                sheets = 20,
                paperCostPerSheet = 0.10,
                colorSurchargePerPage = 0.25,
                currency = "EGP"
            )
        )!!
        assertEquals(PrintCostEstimator.Basis.USER_DEFINED, result.basis)
        assertEquals(2.0, result.breakdown["paper"]!!, 0.0001)
        assertEquals(2.0, result.breakdown["color"]!!, 0.0001)
        assertEquals(4.0, result.total, 0.0001)
        assertTrue(result.incomplete.isEmpty())
    }

    @Test
    fun `unknown sheet count leaves paper out of the total instead of inventing sheets`() {
        val result = PrintCostEstimator.estimate(
            PrintCostEstimator.Input(
                pages = 10,
                copies = 2,
                colorPages = 4,
                paperCostPerSheet = 0.10,
                colorSurchargePerPage = 0.25,
                currency = "EGP"
            )
        )!!
        assertEquals(listOf("paper"), result.incomplete)
        assertNull(result.breakdown["paper"])
        // 0.25 x 4 colour pages x 2 copies: a lower bound, the paper part is missing.
        assertEquals(2.0, result.total, 0.0001)
    }

    @Test
    fun `measured consumption is marked actual`() {
        val result = PrintCostEstimator.estimate(
            PrintCostEstimator.Input(
                pages = 1,
                copies = 1,
                tonerCostPerPercent = 0.5,
                measuredTonerPercentPerPage = 2.0,
                actualConsumptionMeasured = true,
                // A money total needs a currency; the estimator never invents one.
                currency = "EGP"
            )
        )!!
        assertEquals(PrintCostEstimator.Basis.ACTUAL, result.basis)
        assertEquals(1.0, result.total, 0.0001)
    }
}
