package com.mtolba.printerhubpro.network

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins that the caller's cancellation token reaches the engine's cancel (SsdpDiscovery.discover
 * passes `RustNetBridge.ssdpCancel()` as `onCancel`). Without this relay a stop waits out the
 * whole search budget.
 */
class SsdpCancelRelayTest {

    @Test
    fun cancelling_the_callers_token_invokes_the_engine_cancel() = runBlocking {
        val token = AtomicBoolean(false)
        val engineCancels = AtomicInteger(0)
        val result = withTimeout(5_000) {
            SsdpDiscovery.relayCancellation(
                isCancelled = { token.get() },
                onCancel = { engineCancels.incrementAndGet() }
            ) {
                // Stands in for ssdpDiscover: it returns only after the engine was told to stop.
                delay(120)
                token.set(true)
                while (engineCancels.get() == 0) delay(10)
                "stopped"
            }
        }
        assertEquals("stopped", result)
        assertEquals("the engine cancel is relayed exactly once", 1, engineCancels.get())
    }

    @Test
    fun an_uncancelled_search_never_calls_the_engine_cancel() = runBlocking {
        val engineCancels = AtomicInteger(0)
        val result = SsdpDiscovery.relayCancellation(
            isCancelled = { false },
            onCancel = { engineCancels.incrementAndGet() }
        ) {
            delay(200)
            "done"
        }
        assertEquals("done", result)
        assertEquals(0, engineCancels.get())
    }

    @Test
    fun the_discover_entry_point_hands_ssdpCancel_to_the_relay() {
        val relative = "main/java/com/mtolba/printerhubpro/network/SsdpDiscovery.kt"
        val file = listOf(java.io.File("src/$relative"), java.io.File("app/src/$relative")).first { it.exists() }
        val source = file.readText()
        assertTrue(
            "discover() must pass RustNetBridge.ssdpCancel() as the relay's onCancel",
            Regex("""relayCancellation\(isCancelled,\s*onCancel\s*=\s*\{\s*RustNetBridge\.ssdpCancel\(\)\s*\}""").containsMatchIn(source)
        )
    }
}
