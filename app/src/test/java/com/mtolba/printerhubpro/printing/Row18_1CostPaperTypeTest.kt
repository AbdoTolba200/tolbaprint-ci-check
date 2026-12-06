package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 18.1: the cost estimate knows the job's paper type.
 *
 * The estimator already takes a paper type and a price per type, and picks the type's price when the
 * user entered one. Neither bridge call site passed the type, so the estimate was always built as if
 * the job had no paper type at all.
 *
 * The first test is a source guard: the two bridge call sites are the only places the estimator is
 * built for the UI, and both must pass the type. The rest pin the estimator's own rule so the guard
 * cannot pass while the behaviour is wrong.
 */
class Row18_1CostPaperTypeTest {

    private fun hostSource(): String {
        val root = if (File("src/main").isDirectory) File("..") else File(".")
        return File(root, "app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
    }

    @Test
    fun `both bridge call sites pass the paper type to the estimator`() {
        val source = hostSource()
        val calls = Regex("""PrintCostEstimator\.Input\(""").findAll(source).count()
        val withType = Regex("""paperType = call\.argument<String>\(FlutterUiBridgeContract\.ARG_PAPER_TYPE\)""")
            .findAll(source).count()
        assertEquals("every PrintCostEstimator.Input must pass the job's paper type", calls, withType)
        assertTrue("expected at least the two known call sites, found $calls", calls >= 2)
    }

    @Test
    fun `the price entered for the job's paper type is the one used`() {
        val result = PrintCostEstimator.estimate(
            PrintCostEstimator.Input(
                pages = 10,
                copies = 1,
                sheets = 10,
                paperType = "Glossy",
                paperCostByType = mapOf("Glossy" to 2.0, "Plain" to 0.5),
                paperCostPerSheet = 0.5,
                currency = "EGP"
            )
        )
        assertNotNull(result)
        assertEquals(20.0, result!!.breakdown["paper"] ?: -1.0, 0.0001)
    }

    @Test
    fun `a type with no price falls back to the generic sheet price, never another type's`() {
        val result = PrintCostEstimator.estimate(
            PrintCostEstimator.Input(
                pages = 10,
                copies = 1,
                sheets = 10,
                paperType = "Cardstock",
                paperCostByType = mapOf("Glossy" to 2.0),
                paperCostPerSheet = 0.5,
                currency = "EGP"
            )
        )
        assertNotNull(result)
        assertEquals(5.0, result!!.breakdown["paper"] ?: -1.0, 0.0001)
    }
}
