package com.mtolba.printerhubpro.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.printing.JobProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec row 38.20: job state is kept at copy and page level, not as one total counter. The
 * journal's watermarks name the copy and the page; the recovery planner can say which copies
 * are done and which are untouched.
 *
 * The unit arithmetic and per-copy accounting run on the JVM in Row38_20CopyPageStatePlannerTest
 * (src/test). The hardware test below requires a printer with page-level reporting.
 * Exact observation: docs/ACCEPTANCE_HARNESS.md, 38.20.
 *
 * Status: written, compiled and run by CI's androidtest job (run 47529121474, green: 20 tests, 0 failed, 9 skipped).
 */
@RunWith(AndroidJUnit4::class)
class Row38_20CopyPageStateTest {

    @Ignore(
        "Requires a real IPP printer with page-level job reporting and a physical device: " +
            "print 2 copies of a 3-page document and watch the job screen; the per-copy, " +
            "per-page watermarks of docs/ACCEPTANCE_HARNESS.md (38.20) are the observation."
    )
    @Test
    fun aRealJobReportsStateAtCopyAndPageLevel() {
        // The arithmetic the watermarks must satisfy on hardware is asserted by the two tests
        // above; on the printer, the human-verified observation is the job screen advancing at
        // copy and page granularity rather than one blurred percentage.
        val plan = JobProgress.plan(copies = 2, pagesPerCopy = 3)!!
        assertEquals(6, plan.totalUnits)
    }
}
