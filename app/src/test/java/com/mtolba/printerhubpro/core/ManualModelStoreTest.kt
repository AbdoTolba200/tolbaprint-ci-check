package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 51.24 manual model, local only. Driven with an in-memory storage. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class ManualModelStoreTest {
    private class Mem(var failWrites: Boolean = false, var dropWrites: Boolean = false) : ManualModelStorage {
        var data = mapOf<String, String>()
        override fun read() = data
        override fun write(values: Map<String, String>): Boolean {
            if (failWrites) return false
            if (!dropWrites) data = values
            return true
        }
    }

    @Test
    fun aModelIsStoredCleanedAndReadBack() {
        val store = ManualModelStore(Mem())
        assertTrue(store.set("p1", "  LaserJet \n Pro\tM404n  "))
        assertEquals("LaserJet Pro M404n", store.get("p1"))
        assertEquals("", store.get("p2"))
    }

    @Test
    fun aBlankModelOrIdIsRefusedAndNothingChanges() {
        val mem = Mem()
        val store = ManualModelStore(mem)
        assertTrue(store.set("p1", "A"))
        assertFalse(store.set("p1", "   "))
        assertFalse(store.set("", "B"))
        assertFalse(store.set("p\t1", "B"))
        assertEquals(mapOf("p1" to "A"), mem.data)
    }

    @Test
    fun aFailedWriteIsNotReportedAsStored() {
        val store = ManualModelStore(Mem(failWrites = true))
        assertFalse(store.set("p1", "A"))
        assertEquals("", store.get("p1"))
    }

    @Test
    fun aWriteThatDidNotReadBackIsNotReportedAsStored() {
        val store = ManualModelStore(Mem(dropWrites = true))
        assertFalse(store.set("p1", "A"))
    }

    @Test
    fun aLongModelIsCutAtTheLimit() {
        val store = ManualModelStore(Mem())
        assertTrue(store.set("p1", "x".repeat(200)))
        assertEquals(ManualModelStore.MAX_LENGTH, store.get("p1").length)
    }

    @Test
    fun onePrintersModelDoesNotTouchAnothers() {
        val store = ManualModelStore(Mem())
        store.set("p1", "A"); store.set("p2", "B"); store.set("p1", "C")
        assertEquals("C", store.get("p1")); assertEquals("B", store.get("p2"))
    }
}
