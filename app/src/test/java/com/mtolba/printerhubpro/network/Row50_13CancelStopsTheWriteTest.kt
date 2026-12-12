package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.printing.PrintJobCanceledSignal
import com.mtolba.printerhubpro.printing.SendWriteTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Row 50.13, the half that is about the wire: a cancel accepted while a payload is being written must stop
 * the payload, not just the decision.
 *
 * The app-side words were already witnessed; what was not is that the write stops. The chunk loops wrote
 * chunk after chunk and never asked, while the repository's comment claimed "every send loop checks this
 * signal before pushing the next copy/chunk". This drives the loop the Bluetooth path uses - the real one,
 * not a copy - with a stream that counts what it receives, and a cancel that is accepted after the first
 * chunk.
 *
 * What it reads is bytes, not state: the stream's size is the proof. A loop that only consulted a flag and
 * kept writing would fail here, which is the shape of every witness this project has had to rewrite.
 */
class Row50_13CancelStopsTheWriteTest {

    /** Counts what actually reached the sink, which is the only thing this row is about. */
    private class CountingStream : ByteArrayOutputStream() {
        var chunksWritten = 0
        override fun write(b: ByteArray, off: Int, len: Int) {
            chunksWritten++
            super.write(b, off, len)
        }
    }

    @Test
    fun `a cancel accepted after the first chunk stops the payload at that boundary`() {
        val stream = CountingStream()
        // 40 KB is five 8 KB chunks: enough that a loop which ignores the cancel writes four more.
        val bytes = ByteArray(40_000)
        var asks = 0
        val tracker = SendWriteTracker {
            asks++
            if (asks > 1) throw PrintJobCanceledSignal("cancel accepted before the second chunk")
        }
        try {
            PrinterNetworkTools.writeChunked(stream, bytes, null, tracker)
            fail("the write loop finished the payload after the cancel was accepted")
        } catch (expected: PrintJobCanceledSignal) {
            // The signal is the outcome; the byte count below is the claim.
        }
        assertEquals("exactly one chunk may reach the sink", 8_192, stream.size())
        assertEquals("the loop may not ask twice before stopping", 2, asks)
        assertTrue(
            "the tracker must know bytes went out, or the failure would be reported as nothing was sent",
            tracker.wroteAnything
        )
    }

    @Test
    fun `with no check the same payload is written whole, so the case above is about the check`() {
        val stream = CountingStream()
        val bytes = ByteArray(40_000)
        PrinterNetworkTools.writeChunked(stream, bytes, null, SendWriteTracker())
        assertEquals(bytes.size, stream.size())
        assertEquals(5, stream.chunksWritten)
    }
}
