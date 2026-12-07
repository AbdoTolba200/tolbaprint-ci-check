package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Rows 33.1 and 33.6, proved through the production functions the channel handlers call.
 *
 * The reach:
 *  - 33.1: QueueRuntime.queueRowsPayload is what the getQueueRows handler returns
 *    (FlutterFrontendActivity.kt:2477). It builds its rows through QueueRuntime.rows ->
 *    QueueRowsBridge.rows (QueueRuntime.kt:126).
 *  - 33.6: PrintQueueHealth.audit computes the entries; FileQueueAuditStore is the store
 *    PrinterRepository.kt:429 builds on queue-audit.jsonl.
 *
 * What these do NOT cover:
 *  - 33.1: the screen. This proves the payload the host hands to Dart carries each job's state,
 *    printer name, priority, creation time and progress. It does not prove a Flutter widget renders
 *    them.
 *  - 33.6: the append call itself. PrinterRepository.kt:758/:500 is where a real state change is
 *    written to the store, and that file is not touched here, so this proves the entries are
 *    computed and that the store keeps them, not that the repository calls the store on every
 *    change.
 */
class Row33_1_33_6ReachTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun job(
        id: String,
        printerId: String = "p1",
        priority: JobPriority = JobPriority.NORMAL,
        state: QueuedJobState = QueuedJobState.QUEUED,
        seq: Long = 1L,
        enqueuedAt: Long? = 1_000L,
        startedAt: Long? = null
    ) = QueuedJob(
        id = id,
        printerId = printerId,
        priority = priority,
        notBeforeMs = 0L,
        enqueuedSeq = seq,
        state = state,
        enqueuedAtMs = enqueuedAt,
        startedAtMs = startedAt
    )

    /**
     * Row 33.1. Mutation that must make it fail: in QueueRuntime.rows, replace
     * `progress = percents.mapValues { ... }` with `progress = emptyMap()` - progressPercent
     * becomes null and the progress assertion goes red; or in QueueRowsBridge.rows drop
     * `printerNames[job.printerId]` to null, which the name assertion catches.
     */
    @Test
    fun theQueuePayloadCarriesStatePrinterPriorityTimeAndProgress() {
        val jobs = listOf(
            job("j1", priority = JobPriority.HIGH, state = QueuedJobState.RUNNING, seq = 1L, startedAt = 2_000L),
            job("j2", seq = 2L, enqueuedAt = 1_500L)
        )
        val payload = QueueRuntime.queueRowsPayload(
            jobs = jobs,
            printerNames = mapOf("p1" to "Office HP"),
            percents = mapOf("j1" to 40),
            nowMs = 10_000L
        )
        @Suppress("UNCHECKED_CAST")
        val rows = payload["rows"] as List<Map<String, Any?>>
        assertEquals(2, rows.size)
        // Running first, whatever the enqueue order: the queue screen shows what is printing.
        assertEquals("j1", rows[0]["jobId"])
        assertEquals("RUNNING", rows[0]["state"])
        assertEquals("Office HP", rows[0]["printerName"])
        assertEquals("HIGH", rows[0]["priority"])
        assertEquals(1_000L, rows[0]["createdAtMs"] as Long)
        assertEquals(40, rows[0]["progressPercent"] as Int)
        assertEquals("QUEUED", rows[1]["state"])
        assertEquals(1_500L, rows[1]["createdAtMs"] as Long)
    }

    /**
     * Row 33.6. Mutation that must make it fail: delete the PRIORITY branch in
     * PrintQueueHealth.audit (PrintQueueHealth.kt:95-97). The priority assertion goes red; delete
     * the ENQUEUED branch (:84-87) and the enqueued assertion goes red.
     */
    @Test
    fun everyQueueChangeBecomesAnEntryThatSurvivesTheFile() {
        val before = listOf(job("j1"))
        val after = listOf(
            job("j1", priority = JobPriority.HIGH, state = QueuedJobState.RUNNING),
            job("j2", printerId = "p2", seq = 2L)
        )
        val entries = PrintQueueHealth.audit(before, after, 5_000L)

        assertTrue("a new job is not recorded", entries.any { it.jobId == "j2" && it.kind == "ENQUEUED" })
        assertTrue("a state change is not recorded", entries.any { it.jobId == "j1" && it.kind == "STATE" })
        assertTrue("a priority change is not recorded", entries.any { it.jobId == "j1" && it.kind == "PRIORITY" })

        val store = FileQueueAuditStore(File(tmp.root, "queue-audit.jsonl"))
        assertTrue("the store refused the entries", store.append(entries))
        val loaded = store.load()
        assertEquals(entries.size, loaded.size)
        assertTrue(loaded.any { it.kind == "PRIORITY" })
        assertTrue(loaded.any { it.kind == "ENQUEUED" })
    }
}
