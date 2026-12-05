package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.repo.PrintJobQueueHolder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reach, not symbols. Each test fails if the wiring it names is taken out:
 *
 * - holderQueueSchedulesThroughTheSharedScheduler: remove `scheduler = QueueRuntime.scheduler` from
 *   PrintJobQueueHolder and takeNext returns the first-enqueued job instead of the shorter one.
 * - payloadRowsCarryEstimatesFromTheSharedScheduler: build the wait list without QueueRuntime.scheduler (or pass an
 *   empty list to QueueRowsBridge.rows) and startsInMs/finishesInMs are null and confidence is UNKNOWN.
 * - handlerAnswersFromTheRuntimeNotTheLegacyRows: point METHOD_GET_QUEUE_ROWS back at QueueRowsPayload.of(repo.queueRows())
 *   and the source no longer calls QueueRuntime.queueRowsPayload.
 *
 * The queue holder is process-wide, so every test uses ids and a printer id no other test uses, and cleans up.
 */
class QueueRuntimeReachTest {
    private val printer = "reach-printer-${System.nanoTime()}"
    private val ids = mutableListOf<String>()

    @After
    fun cleanUp() {
        ids.forEach {
            PrintJobQueueHolder.queue.cancel(it)
            QueueRuntime.forget(it)
        }
        PrintJobQueueHolder.queue.purgeFinished()
    }

    private fun id(name: String) = "$name-${System.nanoTime()}".also { ids += it }

    @Test
    fun holderQueueSchedulesThroughTheSharedScheduler() {
        val longJob = id("long")
        val shortJob = id("short")
        assertTrue(PrintJobQueueHolder.queue.enqueue(longJob, printer))
        assertTrue(PrintJobQueueHolder.queue.enqueue(shortJob, printer))
        QueueRuntime.recordDuration(longJob, 600_000L)
        QueueRuntime.recordDuration(shortJob, 30_000L)

        val taken = PrintJobQueueHolder.queue.takeNext(printer)

        assertNotNull(taken)
        // The queue's own order would start longJob (enqueued first). Only the scheduler puts shortJob first.
        assertEquals(shortJob, taken!!.id)
        assertEquals(0L, PrintJobQueueHolder.queue.schedulerFailureCount)
    }

    @Test
    fun durationsWrittenOnceAreReadLiveByTheSchedulerTheQueueCalls() {
        val a = id("a")
        PrintJobQueueHolder.queue.enqueue(a, printer)
        QueueRuntime.recordDuration(a, 1_000L)
        // The ledger is a live view: a duration recorded after the scheduler was built is the one it reads.
        assertEquals(1_000L, QueueRuntime.durationsMs[a])
        assertEquals(a, QueueRuntime.scheduler.nextJobId(printer, PrintJobQueueHolder.queue.snapshot(printer), 0L))
    }

    @Test
    fun payloadRowsCarryEstimatesFromTheSharedScheduler() {
        val running = id("run")
        val next = id("next")
        val unknown = id("unk")
        val q = PrintJobQueueHolder.queue
        q.enqueue(running, printer); q.enqueue(next, printer); q.enqueue(unknown, printer)
        QueueRuntime.recordDuration(running, 10_000L)
        QueueRuntime.recordDuration(next, 20_000L)
        assertEquals(running, q.takeNext(printer)!!.id) 
        val jobs = q.snapshot(printer)

        val payload = QueueRuntime.queueRowsPayload(jobs, mapOf(printer to "Office"), mapOf(running to 40), 0L)

        assertEquals(true, payload["ok"])
        @Suppress("UNCHECKED_CAST")
        val rows = payload["rows"] as List<Map<String, Any?>>
        assertEquals(3, rows.size)
        rows.forEach { assertEquals(QueueRowsBridge.KEYS + listOf("holdKind", "holdReason", "estimateBasisSends"), it.keys.toList()) }
        val byId = rows.associateBy { it["jobId"] }
        assertEquals("Office", byId[running]!!["printerName"])
        assertEquals(40, byId[running]!!["progressPercent"])
        assertEquals(running, rows.first()["jobId"]) // running job first
        assertEquals("ESTIMATED", byId[next]!!["estimateConfidence"])
        assertEquals(10_000L, byId[next]!!["startsInMs"])
        assertEquals(30_000L, byId[next]!!["finishesInMs"])
        // The job behind `next` has no duration: unknown, not "soon".
        assertEquals("UNKNOWN", byId[unknown]!!["estimateConfidence"])
        assertNull(byId[unknown]!!["finishesInMs"])
    }

    @Test
    fun payloadNamesTheOperationsThisPathCannotHonour() {
        val payload = QueueRuntime.queueRowsPayload(emptyList(), emptyMap(), emptyMap(), 0L)
        @Suppress("UNCHECKED_CAST")
        val unsupported = (payload["unsupportedOperations"] as List<Map<String, Any?>>).map { it["operation"] }
        assertEquals(listOf("PRIORITY", "SCHEDULE", "PAUSE"), unsupported)
        assertFalse(unsupported.contains("CANCEL"))
    }

    @Test
    fun percentsComeFromTheLegacyRowsAndSkipIncompleteOnes() {
        val legacy = mapOf<String, Any?>(
            "ok" to true,
            "rows" to listOf(
                mapOf("id" to "j1", "percent" to 55),
                mapOf("id" to "j2", "percent" to null),
                mapOf("percent" to 10)
            )
        )
        assertEquals(mapOf("j1" to 55), QueueRuntime.percentsFrom(legacy))
    }

    @Test
    fun handlerAnswersFromTheRuntimeNotTheLegacyRows() {
        val src = listOf(
            "app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt",
            "src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt"
        ).map(::File).firstOrNull { it.exists() }
        assertNotNull("FlutterFrontendActivity.kt not found from ${File(".").absolutePath}: this guard must load its fixture", src)
        val text = src!!.readText()
        val start = text.indexOf("METHOD_GET_QUEUE_ROWS ->")
        assertTrue("getQueueRows handler missing", start >= 0)
        val body = text.substring(start, minOf(text.length, start + 900))
        assertTrue(body.contains("QueueRuntime.queueRowsPayload("))
        assertFalse(body.contains("QueueRowsPayload.of("))
    }
}
