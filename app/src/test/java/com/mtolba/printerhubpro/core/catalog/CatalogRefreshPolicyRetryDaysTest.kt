package com.mtolba.printerhubpro.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The number the card turns into "retry tomorrow" or "retry on <date>".
 *
 * Same backoff as isDue(): 1, 2, 4 days, capped at 7, counted from the last attempt. The interesting cases are
 * the ends: no failure means no wait to report, and a wait that has already run out means no wait either, so
 * the card says nothing instead of a date in the past.
 */
class CatalogRefreshPolicyRetryDaysTest {
    private val day = CatalogRefreshPolicy.DAY_MS
    private val attemptAt = 1_797_000_000_000L

    @Test
    fun oneFailureWaitsADay() {
        assertEquals(1, CatalogRefreshPolicy.retryInDays(1, attemptAt, attemptAt))
    }

    @Test
    fun theBackoffDoublesAndThenStopsAtAWeek() {
        assertEquals(2, CatalogRefreshPolicy.retryInDays(2, attemptAt, attemptAt))
        assertEquals(4, CatalogRefreshPolicy.retryInDays(3, attemptAt, attemptAt))
        assertEquals(7, CatalogRefreshPolicy.retryInDays(4, attemptAt, attemptAt))
        assertEquals(7, CatalogRefreshPolicy.retryInDays(9, attemptAt, attemptAt))
    }

    @Test
    fun daysAreCountedWholeAndUpward() {
        // Half a day into a one day wait: the next attempt is still part of tomorrow.
        assertEquals(1, CatalogRefreshPolicy.retryInDays(1, attemptAt, attemptAt + day / 2))
        // One millisecond before the wait ends it is still one day away.
        assertEquals(1, CatalogRefreshPolicy.retryInDays(1, attemptAt, attemptAt + day - 1))
    }

    @Test
    fun aWaitThatIsOverIsNotADate() {
        assertNull(CatalogRefreshPolicy.retryInDays(1, attemptAt, attemptAt + day))
        assertNull(CatalogRefreshPolicy.retryInDays(1, attemptAt, attemptAt + 30 * day))
    }

    @Test
    fun noFailureOrNoAttemptMeansNothingToWaitFor() {
        assertNull(CatalogRefreshPolicy.retryInDays(0, attemptAt, attemptAt))
        assertNull(CatalogRefreshPolicy.retryInDays(1, 0, attemptAt))
    }
}
