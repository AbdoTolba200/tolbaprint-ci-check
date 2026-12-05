package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §33: scheduling, estimates, health and audit, all pure and all testable. */
class PrintQueueSchedulerTest {

    private fun job(
        id: String,
        printerId: String = "p1",
        priority: JobPriority = JobPriority.NORMAL,
        notBefore: Long = 0L,
        seq: Long = 1L,
        state: QueuedJobState = QueuedJobState.QUEUED
    ) = QueuedJob(id, printerId, priority, notBefore, seq, state)

    private fun printer(id: String) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    @Test
    fun `a high priority job is not overtaken by a shorter low priority one`() {
        val scheduler = PrintQueueScheduler(mapOf("high" to 5_000L, "low" to 100L))
        val next = scheduler.nextJobId(
            "p1",
            listOf(job("high", priority = JobPriority.HIGH, seq = 1), job("low", priority = JobPriority.LOW, seq = 2)),
            0L
        )
        assertEquals("high", next)
    }

    @Test
    fun `inside one band the shortest expected job goes first`() {
        val scheduler = PrintQueueScheduler(mapOf("slow" to 3_000L, "fast" to 1_000L))
        val next = scheduler.nextJobId(
            "p1",
            listOf(job("slow", seq = 1), job("fast", seq = 2)),
            0L
        )
        assertEquals("fast", next)
    }

    @Test
    fun `a job with no estimate goes after the jobs that have one`() {
        val scheduler = PrintQueueScheduler(mapOf("known" to 5_000L))
        val next = scheduler.nextJobId(
            "p1",
            listOf(job("unknown", seq = 1), job("known", seq = 2)),
            0L
        )
        assertEquals("known", next)
    }

    @Test
    fun `another printer's job is never returned`() {
        val scheduler = PrintQueueScheduler()
        assertNull(scheduler.nextJobId("p1", listOf(job("x", printerId = "p2")), 0L))
    }

    @Test
    fun `a job that is not due yet is never returned`() {
        val scheduler = PrintQueueScheduler()
        assertNull(scheduler.nextJobId("p1", listOf(job("x", notBefore = 10_000L)), 0L))
    }

    @Test
    fun `nothing waiting returns null`() {
        assertNull(PrintQueueScheduler().nextJobId("p1", emptyList(), 0L))
    }

    @Test
    fun `wait estimates are cumulative and marked as estimates`() {
        val scheduler = PrintQueueScheduler(mapOf("a" to 1_000L, "b" to 1_500L))
        val estimates = scheduler.estimateWaits(
            printerId = "p1",
            running = null,
            waiting = listOf(job("a", seq = 1), job("b", seq = 2)),
            nowMs = 0L
        )
        assertEquals(0L, estimates[0].startsInMs)
        assertEquals(1_000L, estimates[0].finishesInMs)
        assertEquals(1_000L, estimates[1].startsInMs)
        assertEquals(2_500L, estimates[1].finishesInMs)
        assertTrue(estimates.all { it.confidence == FactConfidence.ESTIMATED })
    }

    @Test
    fun `an unknown duration makes everything behind it unknown`() {
        val scheduler = PrintQueueScheduler(mapOf("b" to 1_500L))
        val estimates = scheduler.estimateWaits("p1", null, listOf(job("a", seq = 1), job("b", seq = 2)), 0L)
        assertNull(estimates[0].finishesInMs)
        assertNull(estimates[1].startsInMs)
        assertNull(estimates[1].finishesInMs)
        assertEquals(FactConfidence.UNKNOWN, estimates[1].confidence)
    }

    // This test used to assert Health.STUCK. That name stated a conclusion the data cannot support:
    // an old progress record means no progress was reported, not that the job has stopped. The
    // assertion now names the observation, and nothing else about the test changed.
    @Test
    fun `a running job with no progress record for long enough says exactly that`() {
        val scheduler = PrintQueueScheduler()
        val reports = PrintQueueHealth.health(
            jobs = listOf(job("a", state = QueuedJobState.RUNNING)),
            lastProgressAtMs = mapOf("a" to 0L),
            attempts = emptyMap(),
            unreachablePrinters = emptySet(),
            nowMs = 10 * 60 * 1000L
        )
        assertEquals(PrintQueueHealth.Health.NO_PROGRESS_RECORDED, reports.single().health)
        assertTrue(reports.single().detail.isNotEmpty())
    }

    @Test
    fun `a job whose printer vanished is reported as lost connection`() {
        val scheduler = PrintQueueScheduler()
        val reports = PrintQueueHealth.health(
            jobs = listOf(job("a", state = QueuedJobState.RUNNING)),
            lastProgressAtMs = mapOf("a" to 0L),
            attempts = emptyMap(),
            unreachablePrinters = setOf("p1"),
            nowMs = 10_000L
        )
        assertEquals(PrintQueueHealth.Health.LOST_CONNECTION, reports.single().health)
    }

    @Test
    fun `a job that keeps failing is reported as a retry loop`() {
        val scheduler = PrintQueueScheduler()
        val reports = PrintQueueHealth.health(
            jobs = listOf(job("a")),
            lastProgressAtMs = emptyMap(),
            attempts = mapOf("a" to 4),
            unreachablePrinters = emptySet(),
            nowMs = 0L
        )
        assertEquals(PrintQueueHealth.Health.RETRY_LOOP, reports.single().health)
    }

    @Test
    fun `a job with nothing wrong is healthy`() {
        val scheduler = PrintQueueScheduler()
        val reports = PrintQueueHealth.health(
            jobs = listOf(job("a", state = QueuedJobState.RUNNING)),
            lastProgressAtMs = mapOf("a" to 9_000L),
            attempts = emptyMap(),
            unreachablePrinters = emptySet(),
            nowMs = 10_000L
        )
        assertEquals(PrintQueueHealth.Health.HEALTHY, reports.single().health)
    }

    @Test
    fun `the audit records state, priority and removal`() {
        val scheduler = PrintQueueScheduler()
        val before = listOf(
            job("a", priority = JobPriority.NORMAL),
            job("b", state = QueuedJobState.QUEUED, seq = 2)
        )
        val after = listOf(
            job("a", priority = JobPriority.HIGH, state = QueuedJobState.RUNNING)
        )
        val entries = PrintQueueHealth.audit(before, after, 1000L)
        assertTrue(entries.any { it.jobId == "a" && it.kind == "STATE" })
        assertTrue(entries.any { it.jobId == "a" && it.kind == "PRIORITY" })
        assertTrue(entries.any { it.jobId == "b" && it.kind == "REMOVED" })
    }

    @Test
    fun `an operation the path cannot honour is refused with a reason`() {
        // 33.3: judged against what the app's real queue path declares (QueueRuntime.supportedOperations), not a set the
        // test makes up, so changing what the path supports changes what this test expects.
        val scheduler = QueueRuntime.scheduler
        val supported = QueueRuntime.supportedOperations
        assertTrue("fixture guard: the path supports something", supported.isNotEmpty())
        val unsupported = PrintQueueScheduler.Operation.values().filter { it !in supported }
        assertTrue("fixture guard: and refuses something", unsupported.isNotEmpty())
        supported.forEach { assertNull("$it is supported, so it is not refused", scheduler.canPerform(it, supported)) }
        unsupported.forEach { op ->
            val refused = scheduler.canPerform(op, supported)
            assertEquals("OPERATION_UNSUPPORTED_$op", refused?.code)
            assertTrue("the refusal for $op carries a reason text", !refused?.textAr.isNullOrBlank())
        }
        // The scheduler itself still answers by the set it is given.
        assertEquals(
            "OPERATION_UNSUPPORTED_CANCEL",
            PrintQueueScheduler().canPerform(PrintQueueScheduler.Operation.CANCEL, setOf(PrintQueueScheduler.Operation.PAUSE))?.code
        )
        assertNull(PrintQueueScheduler().canPerform(PrintQueueScheduler.Operation.PAUSE, setOf(PrintQueueScheduler.Operation.PAUSE)))
    }

    @Test
    fun `independent jobs are spread over the printers that can take them`() {
        val scheduler = PrintQueueScheduler(mapOf("j1" to 1_000L, "j2" to 1_000L))
        val distribution = scheduler.distribute(
            waiting = listOf(job("j1", seq = 1), job("j2", seq = 2)),
            printers = listOf(printer("p1"), printer("p2")),
            needsByJob = mapOf(
                "j1" to JobNeeds(pages = 2, mediaSize = "A4"),
                "j2" to JobNeeds(pages = 2, mediaSize = "A4")
            )
        )
        assertEquals(2, distribution.assignments.size)
        assertEquals(2, distribution.assignments.map { it.printerId }.distinct().size)
        assertTrue(distribution.unassigned.isEmpty())
    }

    @Test
    fun `a job no printer can take stays unassigned with the reason`() {
        val scheduler = PrintQueueScheduler()
        val distribution = scheduler.distribute(
            waiting = listOf(job("j1")),
            printers = listOf(printer("p1").copy(stateReasons = listOf("media-jam"))),
            needsByJob = mapOf("j1" to JobNeeds(pages = 2, mediaSize = "A4"))
        )
        assertTrue(distribution.assignments.isEmpty())
        assertEquals(listOf("j1"), distribution.unassigned)
        assertTrue(distribution.reasons.any { it.code == "NO_PRINTER_FOR_j1" })
    }
}
