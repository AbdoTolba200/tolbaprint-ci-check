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

    /**
     * 50.13.a: the branch the four tests above never reach. `wrote()` with no argument leaves bytesWritten at
     * zero, so the cancel they feed the tracker takes the pass-through arm and the non-zero arm is never
     * entered. This drives a cancel after a known number of bytes and reads both halves of the answer: the
     * signal type carries the count, and the classifier - which is what the job record's explanationKey comes
     * from - names it CANCELED_AFTER_DATA rather than CANCELED_BY_USER.
     */
    @Test
    fun aCancelAfterBytesWentOutCarriesTheCountAndClassifiesAsCanceledAfterData() {
        val t = SendWriteTracker()
        t.wrote(512) // prefix
        t.wrote(256) // body: the write that landed last before the cancel
        assertEquals(768L, t.bytesWritten)

        val out = t.classify("RAW send", PrintJobCanceledSignal("canceled"))
        assertTrue(out is PrintCanceledAfterDataSignal)
        val signal = out as PrintCanceledAfterDataSignal
        assertEquals(768L, signal.bytesWritten)
        assertTrue(signal.message!!.contains("768 bytes"))
        assertTrue(signal.message!!.contains("cancelled after"))
        assertEquals(PrintErrorClass.CANCELED_AFTER_DATA, PrintErrorClassifier.classify(signal))
        // A cancel that reached the printer's wire is never auto-retried.
        assertFalse(PrintErrorClass.CANCELED_AFTER_DATA.autoRetrySafe)
    }

    /** The zero case the existing tests cover, kept beside the one above so the pair cannot drift apart. */
    @Test
    fun aCancelWithNoBytesWrittenPassesThroughAndStaysCanceledByUser() {
        val t = SendWriteTracker()
        val c = PrintJobCanceledSignal("canceled")
        assertSame(c, t.classify("RAW send", c))
        assertEquals(0L, t.bytesWritten)
        assertEquals(PrintErrorClass.CANCELED_BY_USER, PrintErrorClassifier.classify(c))
        assertTrue(PrintErrorClass.CANCELED_BY_USER.autoRetrySafe.not())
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
