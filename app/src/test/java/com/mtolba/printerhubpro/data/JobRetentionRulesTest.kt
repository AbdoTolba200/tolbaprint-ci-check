package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobRetentionRulesTest {
    @Test
    fun defaultKeepsEverything() {
        assertEquals(0, com.mtolba.printerhubpro.model.AppSettings().jobRetentionDays)
        assertNull(JobRetentionRules.cutoffMillis(1_000_000_000L, 0))
    }

    @Test
    fun onlyTheListedChoicesAreKept() {
        assertEquals(setOf(0, 7, 30, 90, 365), JobRetentionRules.ALLOWED)
        assertEquals(30, JobRetentionRules.apply(0, 30))
        assertEquals(7, JobRetentionRules.apply(7, 31))
        assertEquals(7, JobRetentionRules.apply(7, -1))
        assertEquals(7, JobRetentionRules.apply(7, null))
    }

    @Test
    fun anUnknownStoredValueReadsAsKeepEverything() {
        assertEquals(0, JobRetentionRules.repaired(null))
        assertEquals(0, JobRetentionRules.repaired(12))
        assertEquals(90, JobRetentionRules.repaired(90))
    }

    @Test
    fun cutoffIsThatManyDaysBack() {
        val now = 100L * 24 * 60 * 60 * 1000
        assertEquals(93L * 24 * 60 * 60 * 1000, JobRetentionRules.cutoffMillis(now, 7))
    }

    @Test
    fun aDeleteCountThatCannotBeAccountedForIsRefused() {
        assertTrue(JobRetentionRules.accounted(5, 5))
        assertTrue(JobRetentionRules.accounted(5, 3))
        assertTrue(JobRetentionRules.accounted(0, 0))
        assertFalse(JobRetentionRules.accounted(5, 6))
        assertFalse(JobRetentionRules.accounted(5, -1))
        assertFalse(JobRetentionRules.accounted(-1, 0))
    }

    private fun job(id: String, status: String, createdAt: Long) = JobRetentionRules.JobAge(id, status, createdAt)

    @Test
    fun onlyFinishedJobsOlderThanTheCutoffQualify() {
        val jobs = listOf(
            job("old-done", "SUCCESS", 100),
            job("old-failed", "FAILED", 100),
            job("old-queued", "QUEUED", 100),
            job("old-printing", "PRINTING", 100),
            job("old-pending", "PENDING", 100),
            job("old-submitted", "SUBMITTED", 100),
            job("new-done", "SUCCESS", 900)
        )
        assertEquals(listOf("old-done", "old-failed"), JobRetentionRules.expiredIds(jobs, 500))
    }

    @Test
    fun aJobExactlyAtTheCutoffIsKept() {
        assertEquals(emptyList<String>(), JobRetentionRules.expiredIds(listOf(job("a", "SUCCESS", 500)), 500))
        assertEquals(listOf("a"), JobRetentionRules.expiredIds(listOf(job("a", "SUCCESS", 499)), 500))
    }

    @Test
    fun anUnknownTimestampOrStatusIsNeverReturned() {
        val jobs = listOf(job("zero", "SUCCESS", 0), job("neg", "SUCCESS", -5), job("odd", "WEIRD", 100), job("blank", "", 100))
        assertEquals(emptyList<String>(), JobRetentionRules.expiredIds(jobs, 500))
    }

    @Test
    fun keepEverythingReturnsNothing() {
        assertEquals(emptyList<String>(), JobRetentionRules.expiredIds(listOf(job("a", "SUCCESS", 1)), null))
        assertEquals(emptyList<String>(), JobRetentionRules.expiredIds(emptyList(), 500))
    }
}
