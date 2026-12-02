package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 33.5/33.6 through the one seam a caller uses: a queue snapshot in, health and audit out. The
 * threshold is always passed in, never assumed here, and every "we do not know" the report carries
 * is pinned by a test so it cannot quietly become an answer.
 */
class PrintQueueHealthControllerTest {
    private var now = 10_000L
    private fun controller() = PrintQueueHealthController(clock = { now })
    private val fiveMinutes = 5 * 60 * 1000L

    private fun job(
        id: String,
        printerId: String = "p1",
        state: QueuedJobState = QueuedJobState.RUNNING,
        startedAtMs: Long? = null,
        lastProgressAtMs: Long? = null,
        attempts: Int? = 0
    ) = QueuedJob(
        id = id,
        printerId = printerId,
        priority = JobPriority.NORMAL,
        notBeforeMs = 0L,
        enqueuedSeq = 1L,
        state = state,
        enqueuedAtMs = 0L,
        startedAtMs = startedAtMs,
        lastProgressAtMs = lastProgressAtMs,
        attempts = attempts
    )

    @Test fun aRecentProgressRecordIsHealthy() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", startedAtMs = 0L, lastProgressAtMs = now - 1_000L)),
            noProgressAfterMs = fiveMinutes
        )
        assertEquals(PrintQueueHealth.Health.HEALTHY, report.health.single().health)
        assertTrue(report.measuredFromStart.isEmpty())
    }

    @Test fun silenceIsMeasuredFromTheStartWhenNoProgressWasEverReported() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", startedAtMs = now - fiveMinutes - 1_000L)),
            noProgressAfterMs = fiveMinutes
        )
        assertEquals(PrintQueueHealth.Health.NO_PROGRESS_RECORDED, report.health.single().health)
        assertTrue("the caller has to be able to say it is measured from the start", "a" in report.measuredFromStart)
        assertTrue(report.health.single().detail.isNotEmpty())
    }

    @Test fun aSilenceShorterThanTheCallersThresholdIsNotReported() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", startedAtMs = now - 1_000L)),
            noProgressAfterMs = fiveMinutes
        )
        assertEquals(PrintQueueHealth.Health.HEALTHY, report.health.single().health)
        assertTrue("still measured from the start, just not over the line", "a" in report.measuredFromStart)
    }

    @Test fun theSameJobWithAHigherThresholdIsNotReported() {
        val next = listOf(job("a", startedAtMs = 0L))
        assertEquals(
            PrintQueueHealth.Health.HEALTHY,
            controller().observe(emptyList(), next, noProgressAfterMs = 60_000L).health.single().health
        )
        assertEquals(
            PrintQueueHealth.Health.NO_PROGRESS_RECORDED,
            controller().observe(emptyList(), next, noProgressAfterMs = 1_000L).health.single().health
        )
    }

    @Test fun aJobWithNoTimeAtAllIsUnmeasuredAndIsNotCalledHealthy() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a")),
            noProgressAfterMs = fiveMinutes
        )
        // health() has no way to say "nothing to measure", so it says HEALTHY. The set is what stops
        // a caller from passing that on as good news.
        assertEquals(PrintQueueHealth.Health.HEALTHY, report.health.single().health)
        assertTrue("a job with no times at all must be flagged as unmeasured", "a" in report.unmeasured)
        assertFalse("a" in report.measuredFromStart)
    }

    @Test fun aWaitingJobIsNeverUnmeasured() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", state = QueuedJobState.QUEUED)),
            noProgressAfterMs = fiveMinutes
        )
        assertTrue(report.unmeasured.isEmpty())
        assertEquals(PrintQueueHealth.Health.HEALTHY, report.health.single().health)
    }

    @Test fun progressBeatsTheStartTime() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", startedAtMs = 0L, lastProgressAtMs = now - 1_000L)),
            noProgressAfterMs = fiveMinutes
        )
        assertEquals(PrintQueueHealth.Health.HEALTHY, report.health.single().health)
        assertTrue(report.measuredFromStart.isEmpty())
    }

    @Test fun theQueuesOwnRetryCountReachesTheReport() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", startedAtMs = now, attempts = 4)),
            noProgressAfterMs = fiveMinutes
        )
        assertEquals(PrintQueueHealth.Health.RETRY_LOOP, report.health.single().health)
        assertTrue(report.attemptsUnknown.isEmpty())
    }

    @Test fun aJobWithNoRetryRecordIsNotReportedAsNeverRetried() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", startedAtMs = now, attempts = null)),
            noProgressAfterMs = fiveMinutes
        )
        // health() counts the absence as zero attempts, which is the claim "never retried".
        assertEquals(PrintQueueHealth.Health.HEALTHY, report.health.single().health)
        assertTrue("an unrecorded retry count must be flagged, not passed on as zero", "a" in report.attemptsUnknown)
    }

    @Test fun theTwoKindsOfUnreachableStayDistinctOnTheWayOut() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", printerId = "p1", startedAtMs = now)),
            noProgressAfterMs = fiveMinutes,
            probeUnreachable = setOf("p1"),
            pollUnreachable = setOf("p2")
        )
        assertEquals(PrintQueueHealth.Health.LOST_CONNECTION, report.health.single().health)
        assertEquals(setOf("p1"), report.probeUnreachable)
        assertEquals(setOf("p2"), report.pollUnreachable)
    }

    @Test fun aPollFailureAloneStillReachesHealth() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", printerId = "p2", startedAtMs = now)),
            noProgressAfterMs = fiveMinutes,
            pollUnreachable = setOf("p2")
        )
        assertEquals(PrintQueueHealth.Health.LOST_CONNECTION, report.health.single().health)
    }

    @Test fun theReportCarriesTheInjectedClock() {
        now = 7_777L
        val report = controller().observe(emptyList(), emptyList(), noProgressAfterMs = fiveMinutes)
        assertEquals(7_777L, report.atMs)
        assertTrue(report.health.isEmpty())
    }

    @Test fun theAuditRecordsWhatChangedBetweenSnapshots() {
        val report = controller().observe(
            previous = emptyList(),
            next = listOf(job("a", state = QueuedJobState.QUEUED)),
            noProgressAfterMs = fiveMinutes
        )
        assertTrue("an enqueued job has to leave a record", report.audit.any { it.jobId == "a" && it.kind == "ENQUEUED" })
    }

    @Test fun anUnchangedSnapshotLeavesNoAuditEntries() {
        val snapshot = listOf(job("a", state = QueuedJobState.QUEUED))
        val report = controller().observe(snapshot, snapshot, noProgressAfterMs = fiveMinutes)
        assertTrue(report.audit.isEmpty())
    }
}
