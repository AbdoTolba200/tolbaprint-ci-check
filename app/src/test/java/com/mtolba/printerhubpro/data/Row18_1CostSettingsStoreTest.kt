package com.mtolba.printerhubpro.data

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.printing.CostEstimationSwitch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 18.1: the switch and the per-type prices survive a real store round-trip, and a settings file written before
 * either existed still reads.
 *
 * Settings live in DataStore, not in a Room table, so there is no schema version to bump and no migration to
 * write: a key that was never written reads as absent, and absent is exactly the "never chosen" state the switch
 * needs. That is the same rule the storage patch followed for printer rows - old data reads, nothing is
 * rewritten - applied where this data actually lives.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row18_1CostSettingsStoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun clean() = runBlocking { SettingsStore(context).save(AppSettings()) }

    @Test
    fun `a store written before the switch existed still reads, and its price still turns the estimate on`() =
        runBlocking {
            SettingsStore(context).save(AppSettings(costCurrency = "EGP", paperCostPerSheet = 1.5))
            val read = SettingsStore(context).settings.first()
            assertNull("never chosen is not off", read.costEstimationEnabled)
            assertEquals(1.5, read.paperCostPerSheet, 0.0001)
            assertTrue("no per-type price was ever written", read.paperCostByType.isEmpty())
            assertTrue("the pre-switch rule still applies", CostEstimationSwitch.isOn(read))
        }

    @Test
    fun `an explicit off and the per-type prices round-trip through a second store object`() = runBlocking {
        SettingsStore(context).save(
            AppSettings(
                costCurrency = "EGP",
                paperCostPerSheet = 1.5,
                costEstimationEnabled = false,
                paperCostByType = mapOf("Glossy" to 2.5, "Plain" to 0.5)
            )
        )
        val read = SettingsStore(context).settings.first()
        assertEquals(false, read.costEstimationEnabled)
        assertEquals(mapOf("Glossy" to 2.5, "Plain" to 0.5), read.paperCostByType)
        assertFalse("the user turned it off", CostEstimationSwitch.isOn(read))
    }

    @Test
    fun `choosing again after an explicit off is kept, and clearing the map removes the prices`() = runBlocking {
        val store = SettingsStore(context)
        store.save(AppSettings(costEstimationEnabled = false, paperCostByType = mapOf("Glossy" to 2.0)))
        store.update { it.copy(costEstimationEnabled = true, paperCostByType = emptyMap()) }
        val read = SettingsStore(context).settings.first()
        assertEquals(true, read.costEstimationEnabled)
        assertTrue(read.paperCostByType.isEmpty())
        assertTrue(CostEstimationSwitch.isOn(read))
    }

    @Test
    fun `a price the user typed is not rounded or rewritten on the way out`() = runBlocking {
        SettingsStore(context).save(AppSettings(paperCostByType = mapOf("Glossy" to 0.125)))
        assertEquals(0.125, SettingsStore(context).settings.first().paperCostByType["Glossy"]!!, 0.0)
    }
}
