package com.mtolba.printerhubpro.printing

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Reach for 33.4 / 33.5 and the "why is it waiting" line. Mutations that turn each red:
 * - healthPayloadBeforeAnyPassIsNotMeasuredNotHealthy: make healthPayload return ok=true with no lines when nothing was published.
 * - publishedHealthIsWhatTheEndpointReturns: stop storing in publishHealth.
 * - holdsExplainQueuedJobs: drop `holds` from the row mapping and the hold keys come back null.
 * - distributionNeverGuessesNeeds: pass every waiting job to distribute (empty JobNeeds) and the job without needs gets a printer.
 * - distributionCallsTheSchedulersDistribute: skip distribute and a job with needs appears in neither list.
 * - the three source guards: remove the publish call from reportQueueHealth, the recordedNeedsFor helper, or the handler wiring.
 */
class QueueRuntimeHealthDistributionTest {
    @Before @After
    fun reset() = QueueRuntime.resetHealth()

    private fun source(path: String): String {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/$path", "src/main/java/com/mtolba/printerhubpro/$path")
            .map(::File).firstOrNull { it.exists() }
        assertNotNull("$path not found from ${File(".").absolutePath}: this guard must load its fixture", f)
        return f!!.readText()
    }

    @Test
    fun healthPayloadBeforeAnyPassIsNotMeasuredNotHealthy() {
        val p = QueueRuntime.healthPayload()
        assertEquals(false, p["ok"])
        assertEquals("NOT_MEASURED_YET", p["code"])
        assertFalse(p.containsKey("lines"))
    }

    @Test
    fun publishedHealthIsWhatTheEndpointReturns() {
        QueueRuntime.publishHealth(
            42L,
            listOf(QueueRuntime.HealthLine("j1", "p1", "NOT_MOVED", "LOST_CONNECTION", "gone")),
            setOf("j9")
        )
        val p = QueueRuntime.healthPayload()
        assertEquals(true, p["ok"])
        assertEquals(42L, p["atMs"])
        @Suppress("UNCHECKED_CAST")
        val lines = p["lines"] as List<Map<String, Any?>>
        assertEquals(1, lines.size)
        assertEquals("NOT_MOVED", lines[0]["kind"])
        assertEquals(listOf("j9"), p["attemptsUnknown"])
    }

    @Test
    fun holdsExplainQueuedJobs() {
        val q = PrintJobQueue()
        q.enqueue("a", "frozen-printer"); q.enqueue("b", "paused-printer"); q.enqueue("c", "free-printer")
        q.freezePrinter("frozen-printer", "did not answer")
        q.pausePrinter("paused-printer")
        q.pausePrinter("frozen-printer") // frozen beats paused
        val jobs = q.snapshot()
        val holds = QueueRuntime.holdsFor(q, jobs)
        assertEquals(QueueRuntime.PrinterHold("FROZEN", "did not answer"), holds["frozen-printer"])
        assertEquals(QueueRuntime.PrinterHold("PAUSED", null), holds["paused-printer"])
        assertNull(holds["free-printer"])

        @Suppress("UNCHECKED_CAST")
        val rows = QueueRuntime.queueRowsPayload(jobs, emptyMap(), emptyMap(), 0L, holds)["rows"] as List<Map<String, Any?>>
        val byId = rows.associateBy { it["jobId"] }
        assertEquals("FROZEN", byId["a"]!!["holdKind"])
        assertEquals("did not answer", byId["a"]!!["holdReason"])
        assertEquals("PAUSED", byId["b"]!!["holdKind"])
        assertNull(byId["c"]!!["holdKind"])
    }

    private fun printer(id: String) = PrinterSnapshot(printerId = id, displayName = "Printer $id", reachable = true)

    @Test
    fun distributionNeverGuessesNeeds() {
        val q = PrintJobQueue()
        q.enqueue("with-needs", "p1"); q.enqueue("no-needs", "p1")
        val p = QueueRuntime.distributionPayload(q.snapshot(), listOf(printer("p1"), printer("p2")), mapOf("with-needs" to JobNeeds()))
        assertEquals(listOf("no-needs"), p["needsNotRecorded"])
        @Suppress("UNCHECKED_CAST")
        val assigned = (p["assignments"] as List<Map<String, Any?>>).map { it["jobId"] }
        assertFalse("a job with no recorded needs must not be assigned", assigned.contains("no-needs"))
    }

    @Test
    fun distributionCallsTheSchedulersDistribute() {
        val q = PrintJobQueue()
        q.enqueue("j", "p1")
        val p = QueueRuntime.distributionPayload(q.snapshot(), listOf(printer("p1")), mapOf("j" to JobNeeds()))
        @Suppress("UNCHECKED_CAST")
        val assigned = (p["assignments"] as List<Map<String, Any?>>).map { it["jobId"] }
        @Suppress("UNCHECKED_CAST")
        val unassigned = p["unassigned"] as List<String>
        // distribute decides one way or the other; skipping the call leaves the job in neither list.
        assertTrue(assigned.contains("j") || unassigned.contains("j"))
        assertTrue((p["needsNotRecorded"] as List<*>).isEmpty())
    }

    @Test
    fun repositoryPublishesTheDigestAndSuppliesRecordedNeeds() {
        val repo = source("repo/PrinterRepository.kt")
        val start = repo.indexOf("private fun reportQueueHealth(")
        assertTrue(start >= 0)
        val end = repo.indexOf("\n    }\n", start)
        assertTrue("QueueRuntime.publishHealth must be called inside reportQueueHealth",
            repo.substring(start, end).contains("QueueRuntime.publishHealth("))
        assertTrue(repo.contains("fun recordedNeedsFor("))
    }

    @Test
    fun handlersAreWiredToTheRuntime() {
        val text = source("FlutterFrontendActivity.kt")
        val h = text.indexOf("METHOD_GET_QUEUE_HEALTH ->")
        val d = text.indexOf("METHOD_GET_QUEUE_DISTRIBUTION ->")
        assertTrue(h >= 0 && d >= 0)
        assertTrue(text.substring(h, h + 300).contains("QueueRuntime.healthPayload()"))
        assertTrue(text.substring(d, d + 900).contains("QueueRuntime.distributionPayload("))
        assertTrue(text.substring(d, d + 900).contains("PrintDecisionInputs.snapshot("))
    }
}
