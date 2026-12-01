package com.mtolba.printerhubpro.core

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hold id is the compare-and-set boundary: two concurrent hold() calls with the same id must not
 * both create an entry, because the second would replace the first and orphan a dispatch that is still
 * running. These tests drive the atomic step directly, so they need no Android Context.
 */
class UndoHoldRegistryTest {

    private fun entry(id: String, label: String) =
        UndoHoldRegistry.Entry(id, label, "Printer", 0L, 1_000L) {}

    @Test
    fun concurrent_claims_of_one_id_create_exactly_one_entry() {
        val id = "HOLD_race_test"
        val callers = 16
        val start = CountDownLatch(1)
        val created = AtomicInteger()
        val seen = Collections.synchronizedList(mutableListOf<UndoHoldRegistry.Entry>())
        val threads = (1..callers).map { index ->
            Thread {
                start.await()
                val (entry, isNew) = UndoHoldRegistry.claim(id) { entry(id, "caller-$index") }
                if (isNew) created.incrementAndGet()
                seen.add(entry)
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join(5_000) }

        assertEquals("only one caller may create the hold", 1, created.get())
        assertEquals(callers, seen.size)
        val owner = seen.first()
        assertTrue("every caller must be handed the same live entry", seen.all { it === owner })
        assertSame(owner, UndoHoldRegistry.claim(id) { entry(id, "later") }.first)
    }

    @Test
    fun a_hold_that_is_dispatching_is_never_replaced() {
        val id = "HOLD_dispatching_test"
        val (first, createdFirst) = UndoHoldRegistry.claim(id) { entry(id, "first") }
        assertTrue(createdFirst)
        first.state.set(UndoHoldRegistry.State.DISPATCHING)
        val (second, createdSecond) = UndoHoldRegistry.claim(id) { entry(id, "second") }
        assertSame(first, second)
        assertTrue(!createdSecond)
    }

    @Test
    fun a_finished_hold_can_be_replaced() {
        val id = "HOLD_finished_test"
        val (first, createdFirst) = UndoHoldRegistry.claim(id) { entry(id, "first") }
        assertTrue(createdFirst)
        first.state.set(UndoHoldRegistry.State.DISPATCHED)
        val (second, createdSecond) = UndoHoldRegistry.claim(id) { entry(id, "second") }
        assertTrue(createdSecond)
        assertNotSame(first, second)
        assertEquals("second", second.label)
    }
}
