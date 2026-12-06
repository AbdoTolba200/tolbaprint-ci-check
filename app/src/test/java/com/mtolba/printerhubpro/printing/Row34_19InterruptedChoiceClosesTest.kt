package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.19: the user's choice on an interrupted job closes the entry instead of re-arming it.
 * ContinueFromPage with a page of 1 or more moves the entry to FAILED with its own detail; a page
 * below 1 is refused and nothing changes; PageSelection does the same with an empty range refused.
 *
 * InterruptedChoiceTest checks that page 4 closes the entry and that page 0 returns false. It does not
 * read the detail text exactly, does not check that a refusal leaves the entry untouched, and has no
 * test at all for PageSelection.
 *
 * The page number is a Kotlin Int in a string template (JobCheckpointJournal.kt:504), which always
 * renders ASCII digits whatever the device locale, so the detail is asserted as exact text.
 */
class Row34_19InterruptedChoiceClosesTest {

    private var now = 1_000L

    private fun uncertainJournal(): JobCheckpointJournal {
        val j = JobCheckpointJournal(InMemoryCheckpointStore(), { now })
        j.begin("k", "p")
        j.markSending("k")
        j.markUncertain("k", "timeout after flush")
        assertEquals(CheckpointStage.UNKNOWN, j.get("k")!!.stage)
        return j
    }

    /**
     * Fails at JobCheckpointJournal.kt:500-506 (the ContinueFromPage branch) if page 1 stops being
     * accepted, if the stage is anything but FAILED (for example PREPARED, which would re-arm the key),
     * or if the detail text changes.
     */
    @Test
    fun `continuing from page 1 closes an unknown entry as failed with its detail`() {
        val j = uncertainJournal()
        now = 2_000L
        assertTrue(j.resolveInterrupted("k", InterruptedChoice.ContinueFromPage(1)))
        val cp = j.get("k")!!
        assertEquals(CheckpointStage.FAILED, cp.stage)
        assertEquals("User continued from page 1 as a new job", cp.detail)
        assertEquals(2_000L, cp.updatedAtMs)
        assertTrue(j.pendingUserDecisions().isEmpty())
    }

    /** Same branch: the number in the detail is the page the user chose, not a fixed one. */
    @Test
    fun `the detail carries the chosen page`() {
        val j = uncertainJournal()
        assertTrue(j.resolveInterrupted("k", InterruptedChoice.ContinueFromPage(12)))
        assertEquals("User continued from page 12 as a new job", j.get("k")!!.detail)
    }

    /**
     * Fails at JobCheckpointJournal.kt:501 (`if (choice.page < 1) return false`) if page 0 or a negative
     * page is accepted. Compares the whole entry before and after, so a refusal that still changed the
     * stage, detail or time is caught as well as one that returned true.
     */
    @Test
    fun `a page below 1 is refused and the entry is unchanged`() {
        val j = uncertainJournal()
        val before = j.get("k")!!
        now = 3_000L
        assertFalse(j.resolveInterrupted("k", InterruptedChoice.ContinueFromPage(0)))
        assertFalse(j.resolveInterrupted("k", InterruptedChoice.ContinueFromPage(-3)))
        assertEquals(before, j.get("k"))
        assertEquals(CheckpointStage.UNKNOWN, j.get("k")!!.stage)
        assertEquals(1, j.pendingUserDecisions().size)
    }

    /**
     * Fails at JobCheckpointJournal.kt:509 (`if (range.isEmpty()) return false`) if an empty or blank range is
     * accepted. The range is trimmed first, so blank spaces count as empty. The entry stays UNKNOWN and
     * the user is still asked.
     */
    @Test
    fun `an empty page selection is refused and the entry is unchanged`() {
        val j = uncertainJournal()
        val before = j.get("k")!!
        now = 3_000L
        assertFalse(j.resolveInterrupted("k", InterruptedChoice.PageSelection("")))
        assertFalse(j.resolveInterrupted("k", InterruptedChoice.PageSelection("   ")))
        assertEquals(before, j.get("k"))
        assertEquals(1, j.pendingUserDecisions().size)
    }

    /**
     * Fails at JobCheckpointJournal.kt:507-513 if a real range stops closing the entry as FAILED, or if
     * the detail stops naming the range. The entry is closed, never re-armed: the new job the user chose
     * is a different submission.
     */
    @Test
    fun `a page selection closes the entry as failed and names the range`() {
        val j = uncertainJournal()
        now = 4_000L
        assertTrue(j.resolveInterrupted("k", InterruptedChoice.PageSelection("2-5")))
        val cp = j.get("k")!!
        assertEquals(CheckpointStage.FAILED, cp.stage)
        assertEquals("User chose pages 2-5 as a new job", cp.detail)
        assertEquals(4_000L, cp.updatedAtMs)
        assertTrue(j.pendingUserDecisions().isEmpty())
    }

    /** Both choices act only on an UNKNOWN entry: a closed one cannot be closed again with a new detail. */
    @Test
    fun `a closed entry cannot be resolved a second time`() {
        val j = uncertainJournal()
        assertTrue(j.resolveInterrupted("k", InterruptedChoice.ContinueFromPage(2)))
        val closed = j.get("k")
        assertFalse(j.resolveInterrupted("k", InterruptedChoice.PageSelection("1-3")))
        assertFalse(j.resolveInterrupted("k", InterruptedChoice.ContinueFromPage(5)))
        assertEquals(closed, j.get("k"))
    }
}
