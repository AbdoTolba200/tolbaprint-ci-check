package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Row 34.13 freeze. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class AreaCFreezeRowsTest {
    private val q = PrintJobQueue()

    @Test
    fun `a frozen printer takes no new unit and other printers are unaffected`() {
        q.enqueue("a", "p1"); q.enqueue("b", "p2")
        assertTrue(q.freezePrinter("p1", "printer stopped answering"))
        assertNull(q.takeNext("p1"))
        assertEquals("b", q.takeNext("p2")?.id)
        assertEquals(QueuedJobState.QUEUED, q.get("a")!!.state)
        assertEquals("printer stopped answering", q.freezeReason("p1"))
        assertTrue(q.isPrinterFrozen("p1"))
        assertFalse(q.isPrinterPaused("p1"))
    }

    @Test
    fun `freezing never fails or requeues what was already sent`() {
        q.enqueue("a", "p1"); q.enqueue("b", "p1")
        assertEquals("a", q.takeNext("p1")?.id)
        q.freezePrinter("p1", "jam")
        assertEquals(QueuedJobState.RUNNING, q.get("a")!!.state)
        assertEquals(QueuedJobState.QUEUED, q.get("b")!!.state)
        assertTrue(q.complete("a"))
        assertNull(q.takeNext("p1"))
    }

    @Test
    fun `unfreezing lets the waiting job go and the first reason is kept`() {
        q.enqueue("a", "p1")
        q.freezePrinter("p1", "first")
        q.freezePrinter("p1", "second")
        assertEquals("first", q.freezeReason("p1"))
        assertTrue(q.unfreezePrinter("p1"))
        assertFalse(q.unfreezePrinter("p1"))
        assertNull(q.freezeReason("p1"))
        assertEquals("a", q.takeNext("p1")?.id)
    }

    @Test
    fun `a blank printer or reason is refused`() {
        assertFalse(q.freezePrinter("", "x"))
        assertFalse(q.freezePrinter("p1", " "))
        assertFalse(q.isPrinterFrozen("p1"))
    }
}
