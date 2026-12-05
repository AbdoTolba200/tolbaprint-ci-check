package com.mtolba.printerhubpro.brain.ui

import com.mtolba.printerhubpro.faults.flow.FaultNextFixPort
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The tried keys the bridge hands the next-fix port.
 *
 * A real fix key is a table reference - "vendor|family|kind|value" - so it carries '|' and usually a
 * space. plainId's ID_REGEX (^[A-Za-z0-9_.:-]{1,128}$) dropped every one of them, which left `tried`
 * always empty: the same maker-table fix came back on every press and the web was never reached.
 * This test goes through the bridge's own entry point, which is where the drop happened.
 */
class FaultNextFixTriedKeysTest {

    @After
    fun reset() {
        BrainUiBridge.faultNext = null
    }

    private class RecordingPort : FaultNextFixPort {
        var lastTried: List<String>? = null
        override suspend fun nextFix(jobId: String?, printerId: String, tried: List<String>): Map<String, Any?> {
            lastTried = tried
            return emptyMap()
        }
    }

    private val realKey = "brother|brother-mfc-l2710dw|display_message|Jam Tray"

    @Test
    fun aRealFixKeyReachesThePort() {
        val port = RecordingPort()
        BrainUiBridge.faultNext = port
        runBlocking {
            BrainUiBridge.handle(
                BrainUiBridge.METHOD_FAULT_NEXT_FIX,
                mapOf("printerId" to "p1", "tried" to listOf(realKey))
            )
        }
        assertEquals(listOf(realKey), port.lastTried)
    }

    @Test
    fun aWebKeyReachesThePortToo() {
        val port = RecordingPort()
        BrainUiBridge.faultNext = port
        val webKey = "web|$realKey"
        runBlocking {
            BrainUiBridge.handle(
                BrainUiBridge.METHOD_FAULT_NEXT_FIX,
                mapOf("printerId" to "p1", "tried" to listOf(realKey, webKey))
            )
        }
        assertEquals(listOf(realKey, webKey), port.lastTried)
    }

    @Test
    fun blankKeysAreDroppedAndOrderIsKept() {
        val port = RecordingPort()
        BrainUiBridge.faultNext = port
        runBlocking {
            BrainUiBridge.handle(
                BrainUiBridge.METHOD_FAULT_NEXT_FIX,
                mapOf("printerId" to "p1", "tried" to listOf("", "   ", realKey))
            )
        }
        assertEquals(listOf(realKey), port.lastTried)
    }
}
