package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A job the person held must not take its lane turn.
 *
 * What was wrong: the pause lives in the process-wide queue (PrintJobQueue.holdJob sets PAUSED), the lane takes
 * turns from its own queue, and the only gate before a turn was the printer freeze. So a paused job's lane entry
 * was still QUEUED, the pump took it, and the send ran - the paused row the person saw was a record in a queue
 * the turn-taking never asked.
 *
 * The mutation that must turn this red: dropping the `isJobHeld` question from [PrintTurnScheduler.pump], which
 * makes the first test's block run while the job is held.
 *
 * Written, not run here: no Kotlin compiler on this machine. CI's unit-test job is what proves it.
 */
class PrintTurnSchedulerHoldTest {

    private fun scheduler(process: PrintJobQueue) = PrintTurnScheduler(
        queue = PrintTurnScheduler.newLaneQueue(),
        isHeld = { false },
        isJobHeld = { jobId -> process.isJobHeld(jobId) },
        pollMs = 10L
    )

    @Test
    fun `a held job never takes its turn, and takes it when the hold is released`() = runBlocking {
        val process = PrintJobQueue()
        val lane = scheduler(process)
        assertTrue(process.enqueue("job-held", "printer-1"))
        assertTrue(process.holdJob("job-held", "arrival: waiting for the phone"))

        var ran = false
        val job = launch {
            lane.run("printer-1", info = WaitingJobInfo("job-held", "printer-1", "RAW")) { ran = true }
        }

        // Several poll beats: the lane re-asks on each one, and every answer must be "not this one".
        delay(200)
        assertFalse("a job the person held took its lane turn", ran)

        assertTrue(process.releaseJobHeldFor("job-held", "arrival: waiting for the phone"))
        withTimeout(3_000) { job.join() }
        assertTrue("a released job never took its turn", ran)
    }

    @Test
    fun `a job nobody held takes its turn as before`() = runBlocking {
        val process = PrintJobQueue()
        val lane = scheduler(process)
        assertTrue(process.enqueue("job-free", "printer-1"))

        var ran = false
        withTimeout(3_000) {
            lane.run("printer-1", info = WaitingJobInfo("job-free", "printer-1", "RAW")) { ran = true }
        }
        assertTrue(ran)
    }
}
