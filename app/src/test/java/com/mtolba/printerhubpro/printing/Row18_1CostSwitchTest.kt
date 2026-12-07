package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.data.PaperCostByTypeCodec
import com.mtolba.printerhubpro.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 18.1: the switch, and the stored shape of the per-type prices.
 *
 * The switch has three states, not two. An explicit off wins over any price, an explicit on needs none, and a
 * user who never chose keeps the rule the app had before the switch existed: an estimate only when a price is
 * configured. That last case is the one a two-state default would break, by taking the estimate away from
 * everyone who had already typed a price.
 */
class Row18_1CostSwitchTest {

    @Test
    fun `an explicit off wins over a configured price`() {
        assertFalse(
            CostEstimationSwitch.isOn(
                AppSettings(paperCostPerSheet = 2.0, costEstimationEnabled = false)
            )
        )
    }

    @Test
    fun `never chosen follows the price that exists`() {
        assertTrue(CostEstimationSwitch.isOn(AppSettings(paperCostPerSheet = 1.5)))
    }

    @Test
    fun `never chosen with no price at all is off`() {
        assertFalse(CostEstimationSwitch.isOn(AppSettings()))
    }

    @Test
    fun `an explicit on needs no price to be on`() {
        assertTrue(CostEstimationSwitch.isOn(AppSettings(costEstimationEnabled = true)))
    }

    @Test
    fun `a price for one paper type counts as a configured price`() {
        assertTrue(
            CostEstimationSwitch.isOn(AppSettings(paperCostByType = mapOf("Glossy" to 1.0)))
        )
    }

    @Test
    fun `the per-type map round-trips through its stored shape`() {
        val map = linkedMapOf("Glossy" to 2.5, "Plain" to 0.5)
        assertEquals(map, PaperCostByTypeCodec.decode(PaperCostByTypeCodec.encode(map)))
    }

    @Test
    fun `an empty map stores as nothing and reads back empty`() {
        assertEquals("", PaperCostByTypeCodec.encode(emptyMap()))
        assertTrue(PaperCostByTypeCodec.decode("").isEmpty())
        assertTrue(PaperCostByTypeCodec.decode(null).isEmpty())
    }

    @Test
    fun `a line that cannot be parsed is skipped and the rest survive`() {
        val read = PaperCostByTypeCodec.decode("Glossy=2.5\nnonsense\nPlain=oops\nMatte=1.0")
        assertEquals(mapOf("Glossy" to 2.5, "Matte" to 1.0), read)
    }

    @Test
    fun `a negative or infinite price is never stored`() {
        assertEquals("", PaperCostByTypeCodec.encode(mapOf("Glossy" to -1.0)))
        assertEquals("", PaperCostByTypeCodec.encode(mapOf("Glossy" to Double.NaN)))
        assertTrue(PaperCostByTypeCodec.decode("Glossy=-1.0").isEmpty())
    }

    @Test
    fun `a type name that cannot be stored unambiguously is dropped, not mangled`() {
        assertEquals("", PaperCostByTypeCodec.encode(mapOf("Glo=ssy" to 1.0)))
        assertEquals("", PaperCostByTypeCodec.encode(mapOf("Glo\nssy" to 1.0)))
    }
}
