package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintCostEstimatorGuardTest {
    private fun input(
        pages: Int = 10, copies: Int = 1, sheets: Int? = 10, colorPages: Int? = 0,
        paper: Double? = 0.05, page: Double? = null, colour: Double? = null, currency: String = "EGP"
    ) = PrintCostEstimator.Input(
        pages = pages, copies = copies, colorPages = colorPages, sheets = sheets,
        paperCostPerSheet = paper, pageCost = page, colorSurchargePerPage = colour, currency = currency
    )

    @Test fun `invalid counts give no estimate`() {
        assertNull(PrintCostEstimator.estimate(input(pages = 0)))
        assertNull(PrintCostEstimator.estimate(input(copies = 0)))
        assertNull(PrintCostEstimator.estimate(input(copies = 5000)))
    }

    @Test fun `negative, nan and infinite prices give no estimate`() {
        assertNull(PrintCostEstimator.estimate(input(paper = -1.0)))
        assertNull(PrintCostEstimator.estimate(input(paper = Double.NaN)))
        assertNull(PrintCostEstimator.estimate(input(paper = Double.POSITIVE_INFINITY)))
    }

    @Test fun `blank currency gives no estimate`() {
        assertNull(PrintCostEstimator.estimate(input(currency = " ")))
    }

    @Test fun `paper uses the engine sheet count, not pages times copies`() {
        val duplex = PrintCostEstimator.estimate(input(pages = 10, copies = 2, sheets = 10, paper = 0.1))!!
        assertEquals(1.0, duplex.total, 1e-9)
    }

    @Test fun `unknown sheets make paper incomplete, not free`() {
        assertNull(PrintCostEstimator.estimate(input(sheets = null)))
        val r = PrintCostEstimator.estimate(input(sheets = null, page = 0.2))!!
        assertTrue("paper" in r.incomplete)
        assertEquals(2.0, r.total, 1e-9)
    }

    @Test fun `unknown colour pages make colour incomplete`() {
        val r = PrintCostEstimator.estimate(input(colorPages = null, colour = 0.5))!!
        assertTrue("color" in r.incomplete)
        assertNotNull(r)
    }
}
