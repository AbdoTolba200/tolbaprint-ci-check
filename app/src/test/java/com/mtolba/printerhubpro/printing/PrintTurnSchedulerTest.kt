package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class PrintTurnSchedulerTest {

    private suspend fun waitUntil(cond: () -> Boolean) = withTimeout(5_000) { while (!cond()) delay(5) }

    @Test fun secondJobOnSamePrinterWaitsForFirst() = runBlocking {
        val s = PrintTurnScheduler(PrintTurnScheduler.newLaneQueue())
        val gate = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val a = async(Dispatchers.Default) { s.run("p1") { order += "a-start"; gate.await(); order += "a-end" } }
        waitUntil { order.contains("a-start") }
        val b = async(Dispatchers.Default) { s.run("p1") { order += "b-start" } }
        waitUntil { s.waitingCount("p1") == 1 }
        assertTrue(!order.contains("b-start"))
        gate.complete(Unit)
        a.await(); b.await()
        assertEquals(listOf("a-start", "a-end", "b-start"), order.toList())
    }

    @Test fun differentPrintersRunInParallel() = runBlocking {
        val s = PrintTurnScheduler(PrintTurnScheduler.newLaneQueue())
        val gate = CompletableDeferred<Unit>()
        val started = Collections.synchronizedList(mutableListOf<String>())
        val a = async(Dispatchers.Default) { s.run("p1") { started += "p1"; gate.await() } }
        val b = async(Dispatchers.Default) { s.run("p2") { started += "p2"; gate.await() } }
        waitUntil { started.size == 2 }
        gate.complete(Unit); a.await(); b.await()
    }

    @Test fun highPriorityWaiterRunsBeforeEarlierNormalWaiter() = runBlocking {
        val s = PrintTurnScheduler(PrintTurnScheduler.newLaneQueue())
        val gate = CompletableDeferred<Unit>()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val first = async(Dispatchers.Default) { s.run("p") { order += "first"; gate.await() } }
        waitUntil { order.contains("first") }
        val normal = async(Dispatchers.Default) { s.run("p") { order += "normal" } }
        waitUntil { s.waitingCount("p") == 1 }
        val high = async(Dispatchers.Default) { s.run("p", JobPriority.HIGH) { order += "high" } }
        waitUntil { s.waitingCount("p") == 2 }
        gate.complete(Unit)
        first.await(); normal.await(); high.await()
        assertEquals(listOf("first", "high", "normal"), order.toList())
    }

    @Test fun failureReleasesTheLane() = runBlocking {
        val s = PrintTurnScheduler(PrintTurnScheduler.newLaneQueue())
        try { s.run("p") { error("boom") } } catch (_: IllegalStateException) {}
        assertEquals("ok", withTimeout(5_000) { s.run("p") { "ok" } })
    }

    @Test fun canceledWaiterDoesNotBlockOthers() = runBlocking {
        val s = PrintTurnScheduler(PrintTurnScheduler.newLaneQueue())
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val running = async(Dispatchers.Default) { s.run("p") { started.complete(Unit); gate.await() } }
        withTimeout(5_000) { started.await() }
        val waiter = launch(Dispatchers.Default) { s.run("p") { error("must not run") } }
        waitUntil { s.waitingCount("p") == 1 }
        waiter.cancel(); waiter.join()
        assertEquals(0, s.waitingCount("p"))
        gate.complete(Unit); running.await()
        assertEquals(7, withTimeout(5_000) { s.run("p") { 7 } })
    }
}
