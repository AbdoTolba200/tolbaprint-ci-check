package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A freeze lives on the process-wide queue; the lane has its own queue. These tests pin that a freeze set while a job
 * waits for its turn still holds the lane, and that lifting it lets the job go.
 */
class FrozenLaneHoldTest {
    private fun lane(holder: PrintJobQueue, confirmed: Set<String> = emptySet()) = PrintTurnScheduler(
        queue = PrintTurnScheduler.newLaneQueue(),
        isHeld = { holder.isPrinterFrozen(it) },
        bypassHold = { it in confirmed },
        pollMs = 10L
    )

    @Test fun `a freeze set while a job waits for its turn holds the lane`() = runBlocking {
        val holder = PrintJobQueue()
        holder.freezePrinter("p1", "printer stopped answering")
        assertTrue("fixture: the freeze is on the holder queue", holder.isPrinterFrozen("p1"))
        val s = lane(holder)
        val ran = AtomicBoolean(false)
        val job = async(Dispatchers.Default) { s.run("p1") { ran.set(true) } }
        delay(300)
        assertFalse("the lane must not complete the turn while the printer is frozen", ran.get())
        assertEquals("the job is still waiting", 1, s.waitingCount("p1"))
        holder.unfreezePrinter("p1")
        withTimeout(5_000) { job.await() }
    }

    @Test fun `an unfreeze lets the held job proceed so the hold is not permanent`() = runBlocking {
        val holder = PrintJobQueue()
        holder.freezePrinter("p1", "why")
        val s = lane(holder)
        val ran = AtomicBoolean(false)
        val job = async(Dispatchers.Default) { s.run("p1") { ran.set(true) } }
        delay(100)
        assertFalse(ran.get())
        assertTrue("fixture: the unfreeze removed a real freeze", holder.unfreezePrinter("p1"))
        withTimeout(5_000) { job.await() }
        assertTrue(ran.get())
    }

    @Test fun `a printer that is not frozen is not held and another printer is not held by it`() = runBlocking {
        val holder = PrintJobQueue()
        holder.freezePrinter("p1", "why")
        val s = lane(holder)
        val other = AtomicBoolean(false)
        withTimeout(5_000) { s.run("p2") { other.set(true) } }
        assertTrue(other.get())
    }

    @Test fun `a confirmed resend is not held by the freeze it was let past`() = runBlocking {
        val holder = PrintJobQueue()
        holder.freezePrinter("p1", "why")
        val s = lane(holder, confirmed = setOf("key-1"))
        val ran = AtomicBoolean(false)
        withTimeout(5_000) { s.run("p1", info = WaitingJobInfo("key-1", "p1", "k")) { ran.set(true) } }
        assertTrue(ran.get())
    }

    @Test fun `the lane queue is its own fairness queue and not the holder queue and carries no freeze state`() {
        val a = PrintTurnScheduler.newLaneQueue()
        val b = PrintTurnScheduler.newLaneQueue()
        assertNotSame("every lane gets a fresh queue of its own", a, b)
        val holder = PrintJobQueue()
        holder.freezePrinter("p1", "why")
        assertFalse("a freeze on the holder queue is not visible on a lane queue", a.isPrinterFrozen("p1"))
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
            "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load PrinterRepository.kt from ${File(".").absolutePath}", f)
        val text = f!!.readText()
        val at = text.indexOf("private val printScheduler = PrintTurnScheduler(")
        assertTrue("the lane is built in PrinterRepository", at >= 0)
        val ctor = text.substring(at, text.indexOf("observer = object", at))
        assertTrue("the lane names its own queue", ctor.contains("queue = PrintTurnScheduler.newLaneQueue()"))
        assertFalse("and never takes the holder's", ctor.contains("queue = PrintJobQueueHolder.queue"))
        assertTrue("the freeze reaches the lane through isHeld, read from the holder queue",
            ctor.contains("isHeld = { printerId -> PrintJobQueueHolder.queue.isPrinterFrozen(printerId) }"))
    }
}
