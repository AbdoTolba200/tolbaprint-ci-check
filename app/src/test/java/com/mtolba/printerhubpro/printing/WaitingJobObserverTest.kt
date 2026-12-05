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

class WaitingJobObserverTest {
    private class Recorder : WaitingJobObserver {
        val events = Collections.synchronizedList(mutableListOf<String>())
        var failOnWaiting = false
        override suspend fun onWaiting(jobId: String, info: WaitingJobInfo) {
            if (failOnWaiting) error("db down")
            events += "waiting:${info.submissionKey}"
        }
        override suspend fun onLeftQueue(jobId: String) { events += "left" }
    }

    private val info = WaitingJobInfo("TEXT|p1|x", "p1", "TEXT")
    private suspend fun waitUntil(cond: () -> Boolean) = withTimeout(5_000) { while (!cond()) delay(5) }

    @Test fun immediateJobIsNeverRecorded() = runBlocking {
        val rec = Recorder()
        PrintTurnScheduler(PrintTurnScheduler.newLaneQueue(), observer = rec).run("p1", info = info) { 1 }
        assertTrue(rec.events.isEmpty())
    }

    @Test fun waitingJobIsRecordedThenRemovedWhenItsTurnComes() = runBlocking {
        val rec = Recorder(); val s = PrintTurnScheduler(PrintTurnScheduler.newLaneQueue(), observer = rec)
        val gate = CompletableDeferred<Unit>(); val started = CompletableDeferred<Unit>()
        val a = async(Dispatchers.Default) { s.run("p1") { started.complete(Unit); gate.await() } }
        withTimeout(5_000) { started.await() }
        val b = async(Dispatchers.Default) { s.run("p1", info = info) { "b" } }
        waitUntil { rec.events.contains("waiting:TEXT|p1|x") }
        assertEquals(listOf("waiting:TEXT|p1|x"), rec.events.toList())
        gate.complete(Unit); a.await(); b.await()
        assertEquals(listOf("waiting:TEXT|p1|x", "left"), rec.events.toList())
    }

    @Test fun canceledWaiterIsRemovedFromStorage() = runBlocking {
        val rec = Recorder(); val s = PrintTurnScheduler(PrintTurnScheduler.newLaneQueue(), observer = rec)
        val gate = CompletableDeferred<Unit>(); val started = CompletableDeferred<Unit>()
        val a = async(Dispatchers.Default) { s.run("p1") { started.complete(Unit); gate.await() } }
        withTimeout(5_000) { started.await() }
        val w = launch(Dispatchers.Default) { s.run("p1", info = info) { error("must not run") } }
        waitUntil { rec.events.contains("waiting:TEXT|p1|x") }
        w.cancel(); w.join()
        assertEquals("left", rec.events.last())
        gate.complete(Unit); a.await()
    }

    @Test fun storageFailureNeverBlocksPrinting() = runBlocking {
        val rec = Recorder().apply { failOnWaiting = true }; val s = PrintTurnScheduler(PrintTurnScheduler.newLaneQueue(), observer = rec)
        val gate = CompletableDeferred<Unit>(); val started = CompletableDeferred<Unit>()
        val a = async(Dispatchers.Default) { s.run("p1") { started.complete(Unit); gate.await() } }
        withTimeout(5_000) { started.await() }
        val b = async(Dispatchers.Default) { s.run("p1", info = info) { "ok" } }
        waitUntil { s.waitingCount("p1") == 1 }
        gate.complete(Unit); a.await()
        assertEquals("ok", withTimeout(5_000) { b.await() })
        assertTrue(rec.events.isEmpty())
    }
}
