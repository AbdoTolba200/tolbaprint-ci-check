package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Row33_1QueueRowsBridgeTest {
    private fun q(id: String, p: JobPriority, seq: Long, st: QueuedJobState = QueuedJobState.QUEUED) =
        QueuedJob(id, "pr", p, 0, seq, st, enqueuedAtMs = 100L + seq)

    @Test fun runningFirstThenPriorityThenQueueOrderWithAllKeysPresent() {
        val out = QueueRowsBridge.queueRows(
            listOf(q("low", JobPriority.LOW, 1), q("high", JobPriority.HIGH, 3), q("run", JobPriority.LOW, 2, QueuedJobState.RUNNING)),
            printerNames = mapOf("pr" to "Office"),
            progress = mapOf("run" to (1 to 4)),
            waits = listOf(PrintQueueScheduler.WaitEstimate("high", 1000L, 5000L, FactConfidence.ESTIMATED))
        )
        assertEquals(listOf("run", "high", "low"), out.map { it["jobId"] })
        out.forEach { assertEquals(QueueRowsBridge.KEYS.toSet(), it.keys) }
        assertEquals(25, out[0]["progressPercent"])
        assertEquals("Office", out[0]["printerName"])
        assertEquals("ESTIMATED", out[1]["estimateConfidence"])
        assertNull(out[2]["progressPercent"])
        assertEquals("UNKNOWN", out[2]["estimateConfidence"])
    }
}
