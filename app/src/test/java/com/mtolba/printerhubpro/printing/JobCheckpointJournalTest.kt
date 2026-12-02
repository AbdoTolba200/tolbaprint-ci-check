package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class) // real org.json for the file store
class JobCheckpointJournalTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000L
    private fun journal(store: CheckpointStore = InMemoryCheckpointStore(), retention: Long = 10_000L, max: Int = 200) =
        JobCheckpointJournal(store, { now }, retention, maxEntries = max)

    @Test fun happyPathMovesThroughStages() {
        val j = journal()
        assertTrue(j.begin("k", "p1") is BeginDecision.Proceed)
        assertTrue(j.markSending("k")); assertTrue(j.markAccepted("k")); assertTrue(j.markCompletedConfirmed("k", "printer reported completed"))
        assertEquals(CheckpointStage.COMPLETED, j.get("k")!!.stage)
    }

    @Test fun illegalTransitionsAreRejected() {
        val j = journal(); j.begin("k", "p")
        assertFalse(j.markAccepted("k"))   // not sending yet
        assertFalse(j.markCompletedConfirmed("k", "printer reported completed"))
        assertFalse(j.markSending("missing"))
    }

    @Test fun acceptedKeyIsNotSentAgainWithinRetention() {
        val j = journal(); j.begin("k", "p"); j.markSending("k"); j.markAccepted("k")
        assertTrue(j.begin("k", "p") is BeginDecision.AlreadySent)
        now += 20_000
        assertTrue(j.begin("k", "p") is BeginDecision.Proceed)
    }

    @Test fun concurrentSecondBeginSeesInFlight() {
        val j = journal(); j.begin("k", "p"); j.markSending("k")
        assertTrue(j.begin("k", "p") is BeginDecision.InFlight)
    }

    @Test fun killDuringSendingBecomesUncertainAndNeverAutoResends() {
        val store = InMemoryCheckpointStore()
        val first = journal(store); first.begin("k", "p"); first.markSending("k")
        val second = journal(store)            // process restart
        assertEquals(1, second.recoverAfterRestart().size)
        // 34.7: INTERRUPTED_UNCERTAIN folded into UNKNOWN - the one uncertain state a restart produces.
        assertEquals(CheckpointStage.UNKNOWN, second.get("k")!!.stage)
        assertTrue(second.begin("k", "p") is BeginDecision.NeedsUserConfirmation)
        assertEquals(1, second.pendingUserDecisions().size)
        assertTrue(second.confirmResend("k"))
        assertEquals(2, second.get("k")!!.attempt)
        assertTrue(second.begin("k", "p") is BeginDecision.Proceed)
    }

    @Test fun preparedJobSurvivesRestartAsResumable() {
        val store = InMemoryCheckpointStore()
        journal(store).begin("k", "p")
        val j = journal(store); j.recoverAfterRestart()
        assertEquals(listOf("k"), j.resumable().map { it.idempotencyKey })
    }

    @Test fun failedJobMayBeRetriedWithHigherAttempt() {
        val j = journal(); j.begin("k", "p"); j.markSending("k"); j.markFailed("k", "refused")
        val d = j.begin("k", "p") as BeginDecision.Proceed
        assertEquals(2, d.checkpoint.attempt)
    }

    @Test fun confirmResendOnlyForUncertain() {
        val j = journal(); j.begin("k", "p")
        assertFalse(j.confirmResend("k"))
    }

    @Test fun oldTerminalEntriesPrunedAndCapEnforced() {
        val j = journal(retention = 1_000L, max = 2)
        j.begin("a", "p"); j.markSending("a"); j.markFailed("a", "x")
        now += 2_000
        j.begin("b", "p")
        assertEquals(null, j.get("a"))
        now += 1; j.begin("c", "p"); now += 1; j.begin("d", "p")
        assertTrue(listOf("b", "c", "d").count { j.get(it) != null } <= 2)
    }

    @Test fun fileStoreRoundTripsAndToleratesCorruption() {
        val f = tmp.newFile("cp.json")
        val j = journal(FileCheckpointStore(f)); j.begin("k", "p1"); j.markSending("k")
        val reloaded = FileCheckpointStore(f).load()
        assertEquals(CheckpointStage.SENDING, reloaded.single().stage)
        f.writeText("{not json")
        assertTrue(FileCheckpointStore(f).load().isEmpty())
    }
}
