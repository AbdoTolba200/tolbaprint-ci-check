package com.mtolba.printerhubpro.core.catalog

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that decides whether the app goes to the network, on its own. The refresh is now asked for on every
 * printer contact, so the expensive mistake this guards is a download fired every time a printer is enriched.
 */
class CatalogRefreshPolicyTest {
    private val day = CatalogRefreshPolicy.DAY_MS
    private val now = 1_800_000_000_000L

    private fun due(installed: Boolean, fetchedDaysAgo: Long?, attemptHoursAgo: Long, failures: Int) =
        CatalogRefreshPolicy.isDue(
            installed = installed,
            fetchedAt = fetchedDaysAgo?.let { now - it * day } ?: 0L,
            lastAttemptAt = now - attemptHoursAgo * 3_600_000L,
            failures = failures,
            nowMs = now
        )

    @Test fun nothingInstalledIsDue() {
        assertTrue("first run has nothing to read, so it must download", due(installed = false, fetchedDaysAgo = null, attemptHoursAgo = 100, failures = 0))
    }

    @Test fun aFreshInstallIsNotRetriedOnEveryContact() {
        assertFalse("a download that just failed must not be repeated per printer", due(installed = false, fetchedDaysAgo = null, attemptHoursAgo = 1, failures = 1))
    }

    @Test fun aGoodCheckHoldsForThirtyDays() {
        assertFalse(due(installed = true, fetchedDaysAgo = 29, attemptHoursAgo = 29 * 24, failures = 0))
        assertTrue(due(installed = true, fetchedDaysAgo = 30, attemptHoursAgo = 30 * 24, failures = 0))
    }

    @Test fun failuresBackOffADayThenTwoThenFour() {
        assertFalse(due(installed = true, fetchedDaysAgo = 40, attemptHoursAgo = 20, failures = 1))
        assertTrue(due(installed = true, fetchedDaysAgo = 40, attemptHoursAgo = 25, failures = 1))
        assertFalse(due(installed = true, fetchedDaysAgo = 40, attemptHoursAgo = 40, failures = 2))
        assertTrue(due(installed = true, fetchedDaysAgo = 40, attemptHoursAgo = 49, failures = 2))
        assertFalse(due(installed = true, fetchedDaysAgo = 40, attemptHoursAgo = 90, failures = 3))
        assertTrue(due(installed = true, fetchedDaysAgo = 40, attemptHoursAgo = 97, failures = 3))
    }

    @Test fun theBackoffStopsGrowingAtSevenDays() {
        assertFalse("past three failures the wait is a week, not a fortnight", due(installed = true, fetchedDaysAgo = 40, attemptHoursAgo = 6 * 24, failures = 9))
        assertTrue(due(installed = true, fetchedDaysAgo = 40, attemptHoursAgo = 7 * 24 + 1, failures = 9))
    }

    @Test fun aSuccessfulCheckClearsTheBackoff() {
        assertTrue("a success resets the clock, so the next check is 30 days later, not after a backoff", due(installed = true, fetchedDaysAgo = 30, attemptHoursAgo = 0, failures = 0))
    }
}
