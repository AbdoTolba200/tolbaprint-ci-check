package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrinterModelBinderTest {

    private open class FakeStore(vararg items: PrinterDevice) : PrinterModelStore {
        val rows = items.associateBy { it.id }.toMutableMap()
        override suspend fun getById(id: String) = rows[id]
        override suspend fun upsert(item: PrinterDevice) { rows[item.id] = item }
    }

    private fun dev(id: String) = PrinterDevice(id = id, name = "P-$id", ip = "10.0.0.$id")

    @Test
    fun bind_writes_model_to_that_device_and_leaves_the_other_untouched() = runBlocking {
        val a = dev("1"); val b = dev("2")
        val store = FakeStore(a, b)
        val r = PrinterModelBinder(store) { 42L }.bind("1", "HP LaserJet Pro M404", "hp_m404")
        assertTrue(r is ModelBindResult.Bound)
        val saved = store.rows.getValue("1")
        assertEquals("HP LaserJet Pro M404", saved.catalogModelName)
        assertEquals("hp_m404", saved.modelProfileKey)
        assertEquals("USER_CONFIRMED", saved.catalogSource)
        assertEquals(b, store.rows.getValue("2"))
    }

    @Test
    fun bound_model_persists_for_a_fresh_reader() = runBlocking {
        val store = FakeStore(dev("1"))
        PrinterModelBinder(store).bind("1", "Canon G3420", "canon_g3420")
        assertEquals("Canon G3420", store.getById("1")!!.catalogModelName)
    }

    @Test
    fun write_that_throws_is_a_visible_failure_and_changes_nothing() = runBlocking {
        val a = dev("1")
        val store = object : FakeStore(a) {
            override suspend fun upsert(item: PrinterDevice) = throw IllegalStateException("disk full")
        }
        val r = PrinterModelBinder(store).bind("1", "X", "x")
        assertEquals(ModelBindResult.Failed("WRITE_FAILED", "disk full"), r)
        assertEquals(a, store.rows.getValue("1"))
    }

    @Test
    fun store_that_silently_drops_the_write_is_reported_as_readback_mismatch() = runBlocking {
        val store = object : FakeStore(dev("1")) {
            override suspend fun upsert(item: PrinterDevice) { /* accepts, stores nothing */ }
        }
        val r = PrinterModelBinder(store).bind("1", "X", "x")
        assertTrue("got $r", r is ModelBindResult.Failed && r.code == "READBACK_MISMATCH")
    }

    @Test
    fun unknown_device_fails_and_inserts_nothing() = runBlocking {
        val store = FakeStore(dev("1"))
        val r = PrinterModelBinder(store).bind("9", "X", "x")
        assertTrue(r is ModelBindResult.Failed && r.code == "PRINTER_NOT_FOUND")
        assertEquals(setOf("1"), store.rows.keys)
    }

    @Test
    fun blank_model_is_refused() = runBlocking {
        val store = FakeStore(dev("1"))
        val r = PrinterModelBinder(store).bind("1", "   ", "x")
        assertTrue(r is ModelBindResult.Failed && r.code == "MODEL_EMPTY")
        assertEquals("", store.rows.getValue("1").catalogModelName)
    }
}
