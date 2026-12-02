package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Spec 34.2/34.8/34.9: per-copy, per-page progress and the resume read seam. */
@RunWith(RobolectricTestRunner::class) // real org.json for the file store
class JobResumeProgressTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000L
    private fun journal(store: CheckpointStore = InMemoryCheckpointStore()) =
        JobCheckpointJournal(store, { now })

    @Test fun planSetsUnitsAndRejectsImpossiblePlans() {
        val j = journal()
        j.begin("k", "p1")
        assertTrue(j.setPlan("k", copies = 3, pagesPerCopy = 4))
        assertEquals(12, j.progressOf("k")!!.totalUnits)
        assertFalse(j.setPlan("k", copies = 0, pagesPerCopy = 4))
        assertFalse(j.setPlan("k", copies = 3, pagesPerCopy = 0))
        assertFalse(j.setPlan("missing", copies = 1, pagesPerCopy = 1))
        assertEquals(12, j.progressOf("k")!!.totalUnits)
    }

    @Test fun unitIndexAddressesCopyAndPage() {
        val p = JobProgress.plan(copies = 3, pagesPerCopy = 4)!!
        assertEquals(1, p.unitOf(1, 1))
        assertEquals(5, p.unitOf(2, 1))
        assertEquals(12, p.unitOf(3, 4))
        assertEquals(2, p.copyOf(5))
        assertEquals(1, p.pageOf(5))
        assertEquals(3, p.copyOf(12))
        assertEquals(4, p.pageOf(12))
        assertEquals(-1, p.unitOf(0, 1))
        assertEquals(-1, p.unitOf(4, 1))
        assertEquals(-1, p.unitOf(1, 5))
    }

    @Test fun watermarksNeverMoveBackwards() {
        val j = journal()
        j.begin("k", "p1")
        j.setPlan("k", 2, 3)
        assertTrue(j.recordUnitSubmitted("k", 2, 2))   // unit 5
        assertTrue(j.recordUnitSubmitted("k", 1, 1))   // unit 1: older report
        assertEquals(5, j.progressOf("k")!!.lastSubmittedUnit)
        assertTrue(j.recordUnitConfirmed("k", 1, 3))   // unit 3
        assertTrue(j.recordUnitConfirmed("k", 1, 2))   // unit 2: must not lower it
        assertEquals(3, j.progressOf("k")!!.lastConfirmedUnit)
    }

    @Test fun aUnitOutsideThePlanIsRejected() {
        val j = journal()
        j.begin("k", "p1")
        j.setPlan("k", 1, 2)
        assertFalse(j.recordUnitSubmitted("k", 2, 1))
        assertFalse(j.recordUnitSubmitted("k", 1, 3))
        assertFalse(j.recordUnitSubmitted("k", 0, 1))
        assertEquals(0, j.progressOf("k")!!.lastSubmittedUnit)
    }

    @Test fun remainingAndUncertainUnitsTellTheTruth() {
        val j = journal()
        j.begin("k", "p1")
        j.setPlan("k", 2, 3)          // 6 units
        j.recordUnitSubmitted("k", 1, 1)
        j.recordUnitSubmitted("k", 1, 2)
        j.recordUnitConfirmed("k", 1, 1)
        val p = j.progressOf("k")!!
        assertEquals(5, p.remainingUnits)
        assertEquals(1, p.uncertainUnits) // unit 2 was sent, never confirmed
    }

    @Test fun resumeCandidatesListOnlyUnfinishedJobsWithTheirProgress() {
        val j = journal()
        j.begin("done", "p1"); j.setPlan("done", 1, 1); j.markSending("done"); j.markAccepted("done"); j.markCompletedConfirmed("done", "printer reported completed")
        j.begin("open", "p2"); j.setPlan("open", 2, 2); j.markSending("open"); j.recordUnitSubmitted("open", 1, 1)

        val candidates = j.resumeCandidates()
        assertEquals(1, candidates.size)
        assertEquals("open", candidates[0].idempotencyKey)
        assertEquals(4, candidates[0].progress.totalUnits)
        // Remaining counts every unit the printer has not confirmed, and the unit that was sent but
        // never confirmed is one of them: it may or may not be on paper. Uncertain units are
        // therefore a subset of the remaining ones, not a deduction from them.
        assertEquals(4, candidates[0].remainingUnits)
        assertEquals(1, candidates[0].uncertainUnits)
    }

    @Test fun fileStoreRoundTripsProgress() {
        val file = File(tmp.root, "cp.json")
        val first = JobCheckpointJournal(FileCheckpointStore(file), { now })
        first.begin("k", "p1"); first.setPlan("k", 2, 5)
        first.recordUnitSubmitted("k", 1, 3); first.recordUnitConfirmed("k", 1, 2)

        val second = JobCheckpointJournal(FileCheckpointStore(file), { now })
        val p = second.progressOf("k")!!
        assertEquals(2, p.copies)
        assertEquals(5, p.pagesPerCopy)
        assertEquals(3, p.lastSubmittedUnit)
        assertEquals(2, p.lastConfirmedUnit)
        assertEquals(8, p.remainingUnits)
    }

    @Test fun anEntryWrittenBeforeProgressExistedReadsAsNoPlan() {
        val file = File(tmp.root, "old.json")
        file.writeText(
            """[{"key":"k","printerId":"p1","stage":"PREPARED","attempt":1,"updatedAtMs":10,"detail":""}]"""
        )
        val j = JobCheckpointJournal(FileCheckpointStore(file), { now })
        val p = j.progressOf("k")
        assertEquals(0, p!!.totalUnits)
        assertNull(j.progressOf("missing"))
        assertFalse(j.recordUnitSubmitted("k", 1, 1)) // no plan yet: nothing to record
    }
}
