package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.13.a: a cancel that stopped a send after part of the job was on the wire must not read as a clean
 * cancel.
 *
 * The defect this pins: SendWriteTracker.classify handed the PrintJobCanceledSignal back unchanged however much
 * had been written, and PrintErrorClassifier mapped it to CANCELED_BY_USER - so a job that printed half a page
 * was recorded as cancelled by the user, with nothing on the record to say part of it went out. A record that
 * reads clean and hides what happened is the same family as 51.87 and the arrival hold.
 *
 * What is asserted: the count travels with the failure, the failure is its own type, the type is classified as
 * its own class, and the clean case is unchanged - a cancel before any byte is still exactly the signal it was,
 * so nothing that used to be true stops being true.
 */
class Row50_13aCancelAfterDataTest {

    @Test
    fun `a cancel after bytes went out carries the count and its own type`() {
        val tracker = SendWriteTracker()
        tracker.wrote(8192)
        tracker.wrote(8192)
        val classified = tracker.classify("Bluetooth send failed", PrintJobCanceledSignal("cancel accepted"))
        assertTrue(
            "a cancel after data must not be the clean cancel: ${classified.javaClass.simpleName}",
            classified is PrintCanceledAfterDataSignal
        )
        val afterData = classified as PrintCanceledAfterDataSignal
        assertEquals("the count is what the record needs to say", 16_384L, afterData.bytesWritten)
        assertTrue("the message must carry the number", afterData.message.orEmpty().contains("16384"))
        // Still a cancel, so every catch that already treats a cancel as a cancel keeps working.
        assertTrue(classified is PrintJobCanceledSignal)
    }

    @Test
    fun `a cancel before any byte is the same signal it always was`() {
        val tracker = SendWriteTracker()
        val signal = PrintJobCanceledSignal("cancel accepted before the first chunk")
        assertSame(signal, tracker.classify("Bluetooth send failed", signal))
    }

    @Test
    fun `the classifier gives the after-data cancel its own class`() {
        assertEquals(
            PrintErrorClass.CANCELED_AFTER_DATA,
            PrintErrorClassifier.classify(PrintCanceledAfterDataSignal(4096, "cancelled after 4096 bytes"))
        )
        assertEquals(
            "the clean cancel keeps its class",
            PrintErrorClass.CANCELED_BY_USER,
            PrintErrorClassifier.classify(PrintJobCanceledSignal("cancel accepted"))
        )
        assertTrue(
            "a job that may have printed must never be offered an automatic retry",
            !PrintErrorClass.CANCELED_AFTER_DATA.autoRetrySafe
        )
    }
}
