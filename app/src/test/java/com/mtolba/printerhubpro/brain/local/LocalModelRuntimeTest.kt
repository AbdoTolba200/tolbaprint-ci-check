package com.mtolba.printerhubpro.brain.local

import java.io.File
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalModelRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val data = ByteArray(50_000) { it.toByte() }
    private val task = LocalTask("t", "p", "root ::= \"{}\"", 16, 300)

    private fun runtime(engine: FakeEngine, loc: MemoryLocation = MemoryLocation(data)) =
        LocalModelRuntime(
            ModelInstaller(loc, File(tmp.root, "llm")),
            { engine },
            LocalModelConfig(threads = 2, graceMs = 100, cancelWaitMs = 500),
        )

    private suspend fun awaitState(rt: LocalModelRuntime, pred: (ModelState) -> Boolean) {
        repeat(400) { if (pred(rt.state.value)) return; delay(10) }
        throw AssertionError("state never reached, was " + rt.state.value)
    }

    @Test fun loadsInBackgroundThenReady() = runBlocking {
        val e = FakeEngine()
        val rt = runtime(e)
        assertEquals(ModelState.Absent, rt.state.value)
        rt.startLoad()
        awaitState(rt) { it == ModelState.Ready }
        assertEquals(123L, rt.lastLoadMs)
        val out = rt.infer(task)
        assertTrue(out is LocalOutcome.Output && out.complete)
        rt.close()
    }

    @Test fun inferBeforeReadyIsUnavailableNotBlocking() = runBlocking {
        val rt = runtime(FakeEngine())
        val out = rt.infer(task) // triggers load, returns immediately
        assertTrue(out is LocalOutcome.Unavailable)
        awaitState(rt) { it == ModelState.Ready }
        rt.close()
    }

    @Test fun noModelStaysAbsentAndDoesNotRetry() = runBlocking {
        val loc = MemoryLocation(data, packaged = false)
        val rt = runtime(FakeEngine(), loc)
        rt.startLoad()
        delay(150)
        assertEquals(ModelState.Absent, rt.state.value)
        assertTrue(rt.infer(task) is LocalOutcome.Unavailable)
        assertEquals(0, loc.opens.get())
        rt.close()
    }

    @Test fun engineLoadFailureIsFailedAndRetryable() = runBlocking {
        val e = FakeEngine(loadFails = true)
        val rt = runtime(e)
        rt.startLoad()
        awaitState(rt) { it is ModelState.Failed }
        val s = rt.state.value as ModelState.Failed
        assertEquals(FailReason.LOAD_FAILED, s.reason)
        assertTrue(s.retryable)
        e.loadFails = false
        rt.retry()
        awaitState(rt) { it == ModelState.Ready }
        rt.close()
    }

    @Test fun missingNativeLibraryIsNotRetryable() = runBlocking {
        val rt = LocalModelRuntime(
            ModelInstaller(MemoryLocation(data), File(tmp.root, "llm")),
            { object : LlmEngine by FakeEngine() {
                override fun load(modelPath: String, contextSize: Int, threads: Int): Long =
                    throw UnsatisfiedLinkError("x")
            } },
        )
        rt.startLoad()
        awaitState(rt) { it is ModelState.Failed }
        assertEquals(FailReason.NATIVE_UNAVAILABLE, (rt.state.value as ModelState.Failed).reason)
        rt.retry()
        delay(100)
        assertTrue(rt.state.value is ModelState.Failed)
        rt.close()
    }

    @Test fun corruptModelFails() = runBlocking {
        val d = MemoryLocation(data).descriptor()!!
        val rt = runtime(FakeEngine(), MemoryLocation(data.copyOf(10), descriptorOverride = d))
        rt.startLoad()
        awaitState(rt) { it is ModelState.Failed }
        assertEquals(FailReason.CHECKSUM_MISMATCH, (rt.state.value as ModelState.Failed).reason)
        rt.close()
    }

    @Test fun secondJobWhileRunningIsBusy() = runBlocking {
        val e = FakeEngine().also { it.block = CountDownLatch(1) }
        val rt = runtime(e)
        rt.startLoad(); awaitState(rt) { it == ModelState.Ready }
        val first = async(Dispatchers.Default) { rt.infer(task.copy(budgetMs = 2000)) }
        e.started.await()
        assertTrue(rt.infer(task) is LocalOutcome.Busy)
        e.block!!.countDown()
        first.await()
        rt.close()
    }

    @Test fun overBudgetIsCancelledAndTimesOut() = runBlocking {
        val e = FakeEngine().also { it.block = CountDownLatch(1) } // never finishes on its own
        val rt = runtime(e)
        rt.startLoad(); awaitState(rt) { it == ModelState.Ready }
        val t0 = System.nanoTime()
        val out = rt.infer(task.copy(budgetMs = 200))
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(out is LocalOutcome.TimedOut)
        assertTrue(e.cancelled)
        assertTrue("took $ms", ms < 1500)
        // engine returned after cancel, so the runtime is still usable
        assertEquals(ModelState.Ready, rt.state.value)
        rt.close()
    }

    @Test fun engineThatIgnoresCancelIsMarkedStuck() = runBlocking {
        val e = object : LlmEngine by FakeEngine() {
            override fun generate(request: GenerationRequest): GenerationResult { Thread.sleep(3000); throw LlmException("late") }
        }
        val rt = LocalModelRuntime(
            ModelInstaller(MemoryLocation(data), File(tmp.root, "llm")), { e },
            LocalModelConfig(graceMs = 50, cancelWaitMs = 100),
        )
        rt.startLoad(); awaitState(rt) { it == ModelState.Ready }
        assertTrue(rt.infer(task.copy(budgetMs = 100)) is LocalOutcome.TimedOut)
        assertEquals(FailReason.INFERENCE_STUCK, (rt.state.value as ModelState.Failed).reason)
        rt.close()
    }

    @Test fun engineExceptionBecomesError() = runBlocking {
        val e = FakeEngine(result = { throw LlmException("x") })
        val rt = runtime(e)
        rt.startLoad(); awaitState(rt) { it == ModelState.Ready }
        assertTrue(rt.infer(task) is LocalOutcome.Error)
        rt.close()
    }

    @Test fun tokenCapOutputIsIncomplete() = runBlocking {
        val e = FakeEngine(result = { GenerationResult("{\"a\":", 10, 16, 1, 1, StopReason.MAX_TOKENS) })
        val rt = runtime(e)
        rt.startLoad(); awaitState(rt) { it == ModelState.Ready }
        val o = rt.infer(task) as LocalOutcome.Output
        assertEquals(false, o.complete)
        rt.close()
    }

    @Test fun unloadWhenIdleThenReloadOnDemand() = runBlocking {
        val e = FakeEngine()
        val rt = runtime(e)
        rt.startLoad(); awaitState(rt) { it == ModelState.Ready }
        assertTrue(rt.unloadIfIdle())
        assertTrue(e.closed)
        assertEquals(ModelState.Absent, rt.state.value)
        assertTrue(rt.infer(task) is LocalOutcome.Unavailable)
        awaitState(rt) { it == ModelState.Ready }
        rt.close()
    }
}
