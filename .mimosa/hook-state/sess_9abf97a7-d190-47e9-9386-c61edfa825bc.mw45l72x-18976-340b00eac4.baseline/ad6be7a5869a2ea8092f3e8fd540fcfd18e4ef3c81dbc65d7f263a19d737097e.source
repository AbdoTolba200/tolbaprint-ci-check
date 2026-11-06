package com.mtolba.printerhubpro.repo

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.*
import java.util.concurrent.atomic.AtomicInteger

/**
 * Stress test for PrinterRepository's submission guard logic.
 * This simulates rapid UI clicks and concurrent submission attempts.
 */
class SubmissionGuardStressTest {

    // Mocking the minimal state needed from PrinterRepository for the guard logic
    private val printGuardMutex = Mutex()
    private val activeSubmissionKeys = mutableSetOf<String>()
    private val recentSuccessfulSubmissionAt = linkedMapOf<String, Long>()
    private val duplicateGuardWindowMs = 7000L
    private val maxStoredRecentSubmissionKeys = 200

    private suspend fun <T> runWithSubmissionGuard(
        key: String,
        block: suspend () -> Result<T>
    ): Result<T> {
        val now = System.currentTimeMillis()
        var rejection: Result<T>? = null
        printGuardMutex.withLock {
            trimRecentSubmissions(now)
            val recentlySucceededAt = recentSuccessfulSubmissionAt[key]
            if (key in activeSubmissionKeys) {
                rejection = Result.failure(IllegalStateException("Duplicate print submission blocked: active"))
            } else if (recentlySucceededAt != null && (now - recentlySucceededAt) < duplicateGuardWindowMs) {
                rejection = Result.failure(IllegalStateException("Duplicate print submission blocked: recent"))
            } else {
                activeSubmissionKeys += key
            }
        }
        rejection?.let { return it }

        var success = false
        return try {
            block().also { success = it.isSuccess }
        } finally {
            printGuardMutex.withLock {
                activeSubmissionKeys -= key
                if (success) {
                    recentSuccessfulSubmissionAt[key] = System.currentTimeMillis()
                    while (recentSuccessfulSubmissionAt.size > maxStoredRecentSubmissionKeys) {
                        val oldestKey = recentSuccessfulSubmissionAt.entries.firstOrNull()?.key ?: break
                        recentSuccessfulSubmissionAt.remove(oldestKey)
                    }
                }
            }
        }
    }

    private fun trimRecentSubmissions(now: Long) {
        val expiredKeys = recentSuccessfulSubmissionAt
            .filterValues { now - it >= duplicateGuardWindowMs }
            .keys
            .toList()
        expiredKeys.forEach { recentSuccessfulSubmissionAt.remove(it) }
    }

    @Test
    fun testRapidConcurrentClicks() = runBlocking {
        val submissionKey = "test-job-key"
        val successCount = AtomicInteger(0)
        val failureCount = AtomicInteger(0)
        val totalAttempts = 50

        // Simulate 50 rapid clicks
        val jobs = List(totalAttempts) {
            launch(Dispatchers.Default) {
                val result = runWithSubmissionGuard(submissionKey) {
                    delay(100) // Simulate network/processing work
                    Result.success("Done")
                }
                if (result.isSuccess) {
                    successCount.incrementAndGet()
                } else {
                    failureCount.incrementAndGet()
                    assertTrue("Expected Duplicate rejection, got: ${result.exceptionOrNull()?.message}", 
                        result.exceptionOrNull()?.message?.contains("Duplicate") == true)
                }
            }
        }

        jobs.forEach { it.join() }

        // Only 1 should have succeeded because they were all concurrent
        assertEquals("Exactly one concurrent job should succeed", 1, successCount.get())
        assertEquals("Remaining jobs should be blocked", totalAttempts - 1, failureCount.get())
    }

    @Test
    fun testRecentSuccessRejection() = runBlocking {
        val submissionKey = "recent-success-key"
        
        // 1. First submission succeeds
        val result1 = runWithSubmissionGuard(submissionKey) {
            Result.success("First")
        }
        assertTrue("First submission should succeed", result1.isSuccess)

        // 2. Immediate second submission should be blocked by "recent" window
        val result2 = runWithSubmissionGuard(submissionKey) {
            Result.success("Second")
        }
        assertTrue("Second submission should be blocked", result2.isFailure)
        assertTrue("Expected 'recent' rejection message", result2.exceptionOrNull()?.message?.contains("recent") == true)
    }
}
