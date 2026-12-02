package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException

class JournaledSubmissionTest {
    private var now = 1_000L
    private fun journal(store: CheckpointStore = InMemoryCheckpointStore()) = JobCheckpointJournal(store, { now })

    @Test fun successEndsAcceptedAndBlocksImmediateDuplicate() = runBlocking {
        val j = journal()
        assertTrue(j.runJournaled("k", "p") { Result.success(1) }.isSuccess)
        // This used to assert COMPLETED, which asserted the bug: a successful submit proves the
        // printer accepted the job, not that paper came out (34.2, 34.7). Completion now needs
        // printer evidence, so the duplicate block below is what this test really protects.
        assertEquals(CheckpointStage.ACCEPTED, j.get("k")!!.stage)
        assertTrue(j.runJournaled("k", "p") { Result.success(1) }.isFailure)
    }

    @Test fun sameDocumentCanBePrintedAgainAfterTheDedupeWindow() = runBlocking {
        val j = journal()
        j.runJournaled("k", "p") { Result.success(1) }
        now += 8_000
        assertTrue(j.runJournaled("k", "p") { Result.success(2) }.isSuccess)
    }

    @Test fun provableFailureIsRetryableImmediately() = runBlocking {
        val j = journal()
        assertTrue(j.runJournaled<Int>("k", "p") { Result.failure(ConnectException("refused")) }.isFailure)
        assertEquals(CheckpointStage.FAILED, j.get("k")!!.stage)
        assertTrue(j.runJournaled("k", "p") { Result.success(1) }.isSuccess)
    }

    @Test fun uncertainOutcomeNeedsOneConfirmationThenProceeds() = runBlocking {
        val j = journal()
        j.runJournaled<Int>("k", "p") { Result.failure(PrintOutcomeUncertainException("timeout after flush")) }
        assertEquals(CheckpointStage.UNKNOWN, j.get("k")!!.stage)
        var sent = 0
        val first = j.runJournaled("k", "p") { sent++; Result.success(1) }
        assertTrue(first.isFailure); assertEquals(0, sent)      // refused, nothing sent
        val second = j.runJournaled("k", "p") { sent++; Result.success(1) }
        assertTrue(second.isSuccess); assertEquals(1, sent)     // explicit retry sends once
    }

    @Test fun crashDuringSendThenRestartDoesNotResendSilently() = runBlocking {
        val store = InMemoryCheckpointStore()
        val a = journal(store); a.begin("k", "p"); a.markSending("k")
        val b = journal(store); b.recoverAfterRestart()
        var sent = 0
        assertTrue(b.runJournaled("k", "p") { sent++; Result.success(1) }.isFailure)
        assertEquals(0, sent)
    }

    @Test fun cancellationDuringSendIsStoredAsUncertain() {
        val j = journal()
        try {
            runBlocking { j.runJournaled<Int>("k", "p") { throw kotlinx.coroutines.CancellationException("c") } }
        } catch (_: kotlinx.coroutines.CancellationException) {}
        assertEquals(CheckpointStage.UNKNOWN, j.get("k")!!.stage)
    }
}
