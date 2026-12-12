package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.printing.CancelSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.13: the cancel a person taps has to reach the send that is writing, not just a set of trace ids.
 *
 * The Rust half is witnessed where the loop is (tests/raw_wire.rs: a cancel between two writes stops the
 * payload). This is the Kotlin link in the same chain: the flag a send registers is the flag `requestCancel`
 * sets, and once the send returns, a later cancel does not reach a flag that no longer exists. Both halves
 * matter - the first is what makes a cancel stop bytes, the second is what keeps a pointer from outliving its
 * owner.
 */
class Row50_13CancelFlagReachesTheSendTest {

    private class RecordingSignal : CancelSignal {
        var calls = 0
        override fun cancel() {
            calls++
        }
    }

    private fun traceId(): String = "50.13-" + java.util.UUID.randomUUID()

    @Test
    fun `a cancel accepted while a send is registered reaches that send`() {
        val trace = traceId()
        val signal = RecordingSignal()
        JobTrackingEngine.attachCancelFlag(trace, signal)
        try {
            assertTrue("the first cancel is a new request", JobTrackingEngine.requestCancel(trace))
            assertEquals("the send in flight must be told", 1, signal.calls)
            // A second cancel for the same trace is not a new request, and it does not need to be: the flag is
            // already set, and the loop stops at its next boundary.
            assertTrue("still recorded", JobTrackingEngine.isCancelRequested(trace))
        } finally {
            JobTrackingEngine.detachCancelFlag(trace)
            JobTrackingEngine.clearCancelRequest(trace)
        }
    }

    @Test
    fun `after the send returns a later cancel does not reach the closed flag`() {
        val trace = traceId()
        val signal = RecordingSignal()
        JobTrackingEngine.attachCancelFlag(trace, signal)
        JobTrackingEngine.detachCancelFlag(trace)
        try {
            JobTrackingEngine.requestCancel(trace)
            assertEquals("a detached flag must not be written to", 0, signal.calls)
        } finally {
            JobTrackingEngine.clearCancelRequest(trace)
        }
    }
}
