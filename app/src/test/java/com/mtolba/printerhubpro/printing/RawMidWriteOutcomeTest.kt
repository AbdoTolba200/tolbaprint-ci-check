package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.24: a send whose outcome is not known is Unknown, never Failed, and a retry is not Clear for it.
 *
 * RawSendFailure is what PrinterNetworkTools.sendRawText, sendRawBytes and sendThermalLan throw when Rust's
 * tcp_send result is not ok. The senders themselves reach Rust over JNI and cannot run here, so these tests
 * cover the classification and what the journal does with each result. Needs the Rust patch that gives
 * tcp_send an "outcome" field ("failed" | "uncertain"); without it the field stays at its default "failed".
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class RawMidWriteOutcomeTest {
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })

    private fun run(key: String, failure: Throwable): JobCheckpoint {
        val j = journal()
        runBlocking { j.runJournaled(key, "p1") { Result.failure<Unit>(failure) } }
        return j.get(key)!!
    }

    @Test
    fun anUncertainRawWriteIsUnknownAndRetryIsNotClear() {
        val e = RawSendFailure.of("Rust RAW send failed", "uncertain", "TCP write failed")
        assertTrue(e is PrintOutcomeUncertainException)
        val cp = run("raw", e)
        assertEquals(CheckpointStage.UNKNOWN, cp.stage)
        assertFalse(RetryGatePolicy.gateFor("raw", cp) is RetryGate.Clear)
    }

    @Test
    fun aFailureBeforeAnyByteStaysFailedAndClear() {
        val e = RawSendFailure.of("Rust RAW send failed", "failed", "connect refused")
        assertFalse(e is PrintOutcomeUncertainException)
        assertTrue(e is IllegalStateException)
        val cp = run("raw2", e)
        assertEquals(CheckpointStage.FAILED, cp.stage)
        assertEquals(RetryGate.Clear, RetryGatePolicy.gateFor("raw2", cp))
    }

    @Test
    fun controlAPlainRuntimeFailureStaysFailedAndClear() {
        // The fix must not turn every IllegalStateException into Unknown.
        val cp = run("raw3", IllegalStateException("Rust runtime is required for RAW transport."))
        assertEquals(CheckpointStage.FAILED, cp.stage)
        assertEquals(RetryGate.Clear, RetryGatePolicy.gateFor("raw3", cp))
    }

    @Test
    fun anUnrecognisedOutcomeIsTreatedAsFailedNotUncertain() {
        assertFalse(RawSendFailure.of("x", "", "d") is PrintOutcomeUncertainException)
        assertEquals("Thermal LAN send failed: d", RawSendFailure.of("Thermal LAN send failed", "failed", "d").message)
    }
}
