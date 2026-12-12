package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.49: the whole path from an engine reply to the answer a caller branches on.
 *
 * The engine now answers `"reachable": null` for a probe it never ran, because the local address it
 * was told to leave by is not an IP address. That reply must arrive as `PortAnswer.EngineFailed`
 * and never as `PortAnswer.Closed`: "I could not ask" is not "closed", and a test that only checked
 * the parse would pass while the screen still said closed.
 */
class PingAnswerUnknownIsNotClosedTest {

    private val notSent =
        """{"ok":false,"host":"192.168.1.42","port":9100,"timeoutMs":500,"reachable":null,""" +
            """"portOpen":false,"latencyMs":0,""" +
            """"reason":"localAddress \"nope\" is not an IP address, so the probe did not run.",""" +
            """"error":"BAD_LOCAL_ADDRESS"}"""

    private val refused =
        """{"ok":true,"host":"192.168.1.42","port":9100,"timeoutMs":500,"reachable":false,""" +
            """"portOpen":false,"latencyMs":1,"reason":"refused","error":""}"""

    private val refusedWithState =
        """{"ok":true,"host":"192.168.1.42","port":631,"timeoutMs":500,"reachable":false,""" +
            """"portOpen":false,"latencyMs":1,"reason":"refused","error":"","state":"refused"}"""

    private val timedOutWithState =
        """{"ok":false,"host":"192.168.1.42","port":631,"timeoutMs":500,"reachable":false,""" +
            """"portOpen":false,"latencyMs":500,"reason":"timed out","error":"","state":"timedOut"}"""

    /**
     * 51.2a: the reply's five-state answer reaches the caller intact, and a reply that does not
     * carry it reads as unknown rather than as a refusal. This is the assertion the not-a-printer
     * rule rests on: `couldNotSend` and `timedOut` must never arrive as `refused`.
     */
    @Test
    fun theConnectStateSurvivesTheParseAndAbsenceIsUnknown() {
        assertEquals(
            "refused",
            RustNetBridge.parseTcpProbeReply(refusedWithState, "192.168.1.42", 631, 500).state
        )
        assertEquals(
            "timedOut",
            RustNetBridge.parseTcpProbeReply(timedOutWithState, "192.168.1.42", 631, 500).state
        )
        // The reply that never carried the field: unknown, not a refusal.
        assertEquals(
            "",
            RustNetBridge.parseTcpProbeReply(notSent, "192.168.1.42", 9100, 500).state
        )
    }

    @Test
    fun aReplyThatSaysUnknownParsesAsUnknown() {
        val parsed = RustNetBridge.parseTcpProbeReply(notSent, "192.168.1.42", 9100, 500)
        assertNull(parsed.reachable)
        assertEquals("BAD_LOCAL_ADDRESS", parsed.error)
    }

    @Test
    fun anUnknownReachableIsEngineFailedAndNotClosed() {
        val answer = PrinterNetworkTools.pingAnswerWith("192.168.1.42", 700) { _, _, _ ->
            RustNetBridge.parseTcpProbeReply(notSent, "192.168.1.42", 9100, 500)
        }
        assertTrue(
            "unknown must not read as closed, it was: $answer",
            answer is PrinterNetworkTools.PortAnswer.EngineFailed
        )
        assertEquals(
            "PROBE_NOT_SENT",
            (answer as PrinterNetworkTools.PortAnswer.EngineFailed).reason
        )
    }

    @Test
    fun aRefusedPortStillReadsAsClosed() {
        val answer = PrinterNetworkTools.pingAnswerWith("192.168.1.42", 700) { _, _, _ ->
            RustNetBridge.parseTcpProbeReply(refused, "192.168.1.42", 9100, 500)
        }
        assertTrue(
            "a real refusal is still a closed port, it was: $answer",
            answer is PrinterNetworkTools.PortAnswer.Closed
        )
    }
}
