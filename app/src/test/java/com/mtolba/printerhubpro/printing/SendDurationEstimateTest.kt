package com.mtolba.printerhubpro.printing

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * 33.2: the queue's wait is estimated from how long this printer's recent sends took, and says so when it cannot.
 * Mutations: make recordSendFinished a no-op and the estimate tests fail (rows stay UNKNOWN); make durationsFor ignore
 * the printer average and the same tests fail; make a RUNNING job count its full average (no elapsed subtraction) and
 * the running-job test fails; drop the repository's recordSendFinished call or move it behind a failure and the source
 * guard fails.
 */
class SendDurationEstimateTest {
    @Before @After fun reset() = QueueRuntime.resetSendSamples()

    private fun q(): PrintJobQueue = PrintJobQueue(clock = { 1_000L })

    private fun payloadRows(queue: PrintJobQueue, now: Long): List<Map<String, Any?>> {
        @Suppress("UNCHECKED_CAST")
        return QueueRuntime.queueRowsPayload(queue.snapshot(), emptyMap(), emptyMap(), now)["rows"] as List<Map<String, Any?>>
    }

    @Test fun `with no finished send the wait is unknown and the row says no send has finished`() {
        val queue = q()
        queue.enqueue("a", "p1")
        val row = payloadRows(queue, 1_000L).single()
        assertEquals("UNKNOWN", row["estimateConfidence"])
        assertNull("no finish time from nothing", row["finishesInMs"])
        assertEquals(0, row["estimateBasisSends"])
    }

    @Test fun `after sends finish a queued job gets an estimate from the printer's average`() {
        QueueRuntime.recordSendFinished("p1", 20_000L)
        QueueRuntime.recordSendFinished("p1", 40_000L)
        assertEquals("fixture guard: two samples", 2, QueueRuntime.sendSampleCount("p1"))
        val queue = q()
        queue.enqueue("a", "p1"); queue.enqueue("b", "p1"); queue.enqueue("c", "p2")
        val rows = payloadRows(queue, 1_000L).associateBy { it["jobId"] }
        // a starts now, b starts after a's average (30 s), finishes after two averages.
        assertEquals("ESTIMATED", rows["a"]!!["estimateConfidence"])
        assertEquals(0L, rows["a"]!!["startsInMs"])
        assertEquals(30_000L, rows["a"]!!["finishesInMs"])
        assertEquals(30_000L, rows["b"]!!["startsInMs"])
        assertEquals(60_000L, rows["b"]!!["finishesInMs"])
        assertEquals(2, rows["a"]!!["estimateBasisSends"])
        // another printer has no samples: still unknown, not borrowed from p1
        assertEquals("UNKNOWN", rows["c"]!!["estimateConfidence"])
        assertEquals(0, rows["c"]!!["estimateBasisSends"])
    }

    @Test fun `only the last five sends count and bad samples are ignored`() {
        listOf(1_000L, 1_000L, 1_000L, 1_000L, 1_000L, 7_000L).forEach { QueueRuntime.recordSendFinished("p1", it) }
        QueueRuntime.recordSendFinished("p1", 0L); QueueRuntime.recordSendFinished("p1", -5L); QueueRuntime.recordSendFinished(" ", 5L)
        assertEquals(5, QueueRuntime.sendSampleCount("p1"))
        val queue = q(); queue.enqueue("a", "p1")
        assertEquals(2_200L, payloadRows(queue, 1_000L).single()["finishesInMs"]) // (4*1000 + 7000) / 5
    }

    @Test fun `a running job counts only what is left of the average and nothing once it ran past it`() {
        QueueRuntime.recordSendFinished("p1", 30_000L)
        val queue = PrintJobQueue(clock = { 1_000L })
        queue.enqueue("run", "p1"); queue.enqueue("next", "p1")
        assertEquals("run", queue.takeNext("p1")?.id) // startedAtMs = 1000
        val soon = payloadRows(queue, 11_000L).associateBy { it["jobId"] } // 10 s elapsed, 20 s left
        assertEquals(20_000L, soon["next"]!!["startsInMs"])
        val late = payloadRows(queue, 41_000L).associateBy { it["jobId"] } // 40 s elapsed, past the average
        assertEquals("UNKNOWN", late["next"]!!["estimateConfidence"])
        assertNull(late["next"]!!["startsInMs"])
    }

    @Test fun `a job with its own recorded duration keeps it and carries no basis`() {
        QueueRuntime.recordSendFinished("p1", 30_000L)
        QueueRuntime.recordDuration("own", 5_000L)
        try {
            val queue = q(); queue.enqueue("own", "p1")
            val row = payloadRows(queue, 1_000L).single()
            assertEquals(5_000L, row["finishesInMs"])
            assertNull(row["estimateBasisSends"])
        } finally {
            QueueRuntime.forget("own")
        }
    }

    @Test fun `the send path records a duration only from a send the queue saw start and that succeeded`() {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
            "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load PrinterRepository.kt from ${File(".").absolutePath}", f)
        val text = f!!.readText()
        val read = text.indexOf("val sendStartedAtMs = printJobQueue.get(key)?.startedAtMs")
        val close = text.indexOf("printJobQueue.close(", read)
        val record = text.indexOf("QueueRuntime.recordSendFinished(", read)
        assertTrue("the start time is read before the entry closes", read >= 0 && close > read)
        assertTrue("and the sample is recorded after", record > close)
        val guard = text.substring(close, record)
        assertTrue("only a successful send is sampled", guard.contains("outcome.isSuccess && sendStartedAtMs != null"))
    }
}
