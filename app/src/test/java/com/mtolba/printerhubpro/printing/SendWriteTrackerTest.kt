package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.24 for USB and Bluetooth. These tests cover the decision in SendWriteTracker and what the journal does with
 * it. They do NOT prove PrinterNetworkTools.sendUsbBytes, sendThermalUsb, sendBluetoothBytes or
 * sendThermalBluetooth call the tracker correctly: UsbDeviceConnection and BluetoothSocket cannot run here.
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class SendWriteTrackerTest {
    private fun runFailure(key: String, e: Exception): JobCheckpoint {
        val j = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })
        runBlocking { j.runJournaled(key, "p1") { Result.failure<Unit>(e) } }
        return j.get(key)!!
    }

    @Test
    fun aFailureBeforeAnyWriteIsReturnedUnchangedAndStaysFailedAndClear() {
        val t = SendWriteTracker()
        val e = IllegalStateException("USB bulk transfer failed")
        assertSame(e, t.classify("USB send failed", e))
        val cp = runFailure("a", t.classify("USB send failed", e))
        assertEquals(CheckpointStage.FAILED, cp.stage)
        assertEquals(RetryGate.Clear, RetryGatePolicy.gateFor("a", cp))
    }

    @Test
    fun aFailureAfterAWriteIsUncertainUnknownAndNotClear() {
        val t = SendWriteTracker()
        t.wrote()
        val out = t.classify("USB send failed", IllegalStateException("USB bulk transfer failed"))
        assertTrue(out is PrintOutcomeUncertainException)
        val cp = runFailure("b", out)
        assertEquals(CheckpointStage.UNKNOWN, cp.stage)
        assertFalse(RetryGatePolicy.gateFor("b", cp) is RetryGate.Clear)
    }

    @Test
    fun afterCopyOneFullyWentOutAFailureAtByteZeroOfCopyTwoIsStillUncertain() {
        val t = SendWriteTracker()
        repeat(3) { t.wrote() } // prefix, body, suffix of copy 1
        val out = t.classify("Bluetooth send failed", java.io.IOException("Broken pipe"))
        assertTrue(out is PrintOutcomeUncertainException)
    }

    @Test
    fun theCancelSignalAndAnAlreadyUncertainExceptionPassThroughUnchanged() {
        val t = SendWriteTracker()
        t.wrote()
        val c = PrintJobCanceledSignal("canceled")
        val u = PrintOutcomeUncertainException("already uncertain")
        assertSame(c, t.classify("x", c))
        assertSame(u, t.classify("x", u))
    }
}
