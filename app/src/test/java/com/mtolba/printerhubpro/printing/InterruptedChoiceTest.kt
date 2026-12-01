package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptedChoiceTest {
    private var now = 1_000L
    private fun uncertainJournal(): JobCheckpointJournal {
        val j = JobCheckpointJournal(InMemoryCheckpointStore(), { now })
        j.begin("k", "p"); j.markSending("k"); j.markUncertain("k", "timeout after flush")
        return j
    }

    @Test fun dialogModeKeepsTheKeyBlockedUntilTheUserChooses() = runBlocking {
        val j = uncertainJournal()
        var sent = 0
        repeat(2) {
            val r = j.runJournaled("k", "p", secondPressConfirms = false) { sent++; Result.success(1) }
            assertTrue(r.exceptionOrNull() is InterruptedSendException)
        }
        assertEquals(0, sent)
        assertEquals(1, j.pendingUserDecisions().size)
    }

    @Test fun legacyModeStillAllowsTheSecondPress() = runBlocking {
        val j = uncertainJournal()
        assertTrue(j.runJournaled("k", "p") { Result.success(1) }.exceptionOrNull() is InterruptedSendException)
        assertTrue(j.runJournaled("k", "p") { Result.success(1) }.isSuccess)
    }

    @Test fun resendAllRearmsTheKeyAndCountsAnotherAttempt() = runBlocking {
        val j = uncertainJournal()
        assertTrue(j.resolveInterrupted("k", InterruptedChoice.ResendAll))
        assertTrue(j.runJournaled("k", "p", secondPressConfirms = false) { Result.success(1) }.isSuccess)
        assertEquals(2, j.get("k")!!.attempt)
    }

    @Test fun continueFromPageClosesTheEntryAndNeverResendsThatKey() {
        val j = uncertainJournal()
        assertTrue(j.resolveInterrupted("k", InterruptedChoice.ContinueFromPage(4)))
        assertEquals(CheckpointStage.FAILED, j.get("k")!!.stage)
        assertTrue(j.get("k")!!.detail.contains("page 4"))
        assertTrue(j.pendingUserDecisions().isEmpty())
    }

    @Test fun invalidOrWrongStateResolutionsAreRejected() {
        val j = uncertainJournal()
        assertFalse(j.resolveInterrupted("k", InterruptedChoice.ContinueFromPage(0)))
        assertFalse(j.resolveInterrupted("missing", InterruptedChoice.ResendAll))
        j.resolveInterrupted("k", InterruptedChoice.ResendAll)
        assertFalse(j.resolveInterrupted("k", InterruptedChoice.ResendAll)) // already PREPARED
    }
}
