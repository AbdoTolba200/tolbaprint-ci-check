package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryGatePolicyTest {

    private fun payload(range: String = "All", copies: Int = 1, quality: PrintQuality = PrintQuality.NORMAL) = PrintPayload(
        protocol = PrinterProtocol.IPP, paperSource = PaperSource.AUTO, copies = copies,
        orientation = PageOrientation.PORTRAIT, paperSize = PaperSize.A4, quality = quality,
        colorMode = ColorMode.MONO, duplexMode = DuplexMode.SIMPLEX, margins = "", pageRange = range
    )

    private fun cp(stage: CheckpointStage) = JobCheckpoint("k1", "p1", stage, 1, 0L)

    // ---- gate stage matrix (all seven journal stages, plus no entry and no remembered key) ----

    @Test fun uncertainOriginalNeedsTheUsersDecision() {
        assertEquals(RetryGate.DecisionRequired("k1"), RetryGatePolicy.gateFor("k1", cp(CheckpointStage.UNKNOWN)))
    }

    @Test fun sendingAcceptedPrintingAndCompletedOriginalsAreBlocked() {
        listOf(CheckpointStage.SENDING, CheckpointStage.ACCEPTED, CheckpointStage.PRINTING, CheckpointStage.COMPLETED).forEach {
            assertEquals(it.name, RetryGate.Blocked(it), RetryGatePolicy.gateFor("k1", cp(it)))
        }
    }

    @Test fun preparedAndFailedOriginalsAreClear() {
        assertEquals(RetryGate.Clear, RetryGatePolicy.gateFor("k1", cp(CheckpointStage.PREPARED)))
        assertEquals(RetryGate.Clear, RetryGatePolicy.gateFor("k1", cp(CheckpointStage.FAILED)))
    }

    @Test fun noJournalEntryOrNoRememberedKeyMeansAllow() {
        assertEquals(RetryGate.Clear, RetryGatePolicy.gateFor("k1", null))
        assertEquals(RetryGate.Clear, RetryGatePolicy.gateFor(null, cp(CheckpointStage.UNKNOWN)))
    }

    @Test fun aCompletionWithoutEvidenceIsRefusedSoItCannotBlockALaterAskByMistake() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        journal.begin("k1", "p1"); journal.markSending("k1"); journal.markAccepted("k1")
        assertFalse(journal.markCompletedConfirmed("k1", "  "))
        assertEquals(CheckpointStage.ACCEPTED, journal.get("k1")!!.stage)
    }

    @Test fun anOldStoredInterruptedStageStillLoadsAndStillAsksTheUser() {
        // A JVM temp-file prefix must be at least three characters. "cp" threw here before any assertion ran,
        // so this test never tested anything: the old stored stage and the user question it names were unverified.
        val f = java.io.File.createTempFile("cp-store", ".json"); f.deleteOnExit()
        f.writeText("""[{"key":"k1","printerId":"p1","stage":"INTERRUPTED_UNCERTAIN","attempt":1,"updatedAtMs":0}]""")
        val loaded = FileCheckpointStore(f).load()
        assertEquals(1, loaded.size)
        assertEquals(CheckpointStage.UNKNOWN, loaded[0].stage)
        assertEquals(RetryGate.DecisionRequired("k1"), RetryGatePolicy.gateFor("k1", loaded[0]))
    }

    @Test fun everyStageIsCovered() {
        CheckpointStage.values().forEach { RetryGatePolicy.gateFor("k1", cp(it)) } // no stage may throw
    }

    // ---- pairing of the attempt record with the cache record ----

    private fun rec(key: String, printer: String = "p1", doc: String = "a.pdf", hash: String = "h1", p: PrintPayload = payload()) =
        RetryRecord(key, printer, doc, hash, p)
    private fun cache(r: RetryRecord, sha: String = "abc") = RetryCache(r, "IPP", "file", 10L, sha)

    @Test fun failedRetryOfTheSameDocumentUsesTheFailedAttemptsKeyAndSettings() {
        val success = rec("kOld", p = payload(copies = 1))
        val failed = rec("kNew", p = payload(copies = 4, quality = PrintQuality.HIGH))
        val basis = RetryGatePolicy.basis(cache(success), failed, "p1")
        assertEquals("kNew", basis.gateKey)
        assertEquals(4, basis.payload!!.copies)
    }

    @Test fun anAttemptForAnotherDocumentSaysNothingAboutThisJob() {
        val success = rec("kOld", doc = "a.pdf", p = payload(copies = 2))
        val other = rec("kOther", doc = "b.pdf")
        val basis = RetryGatePolicy.basis(cache(success), other, "p1")
        assertEquals(null, basis.gateKey) // no evidence, allow
        assertEquals(2, basis.payload!!.copies) // the cached send's own settings
    }

    @Test fun sameNameDifferentDocumentCannotPair() {
        // Two different files can share a display name on one printer. The hash keeps them apart, so
        // the other document's journal entry is never used as evidence about this one.
        val success = rec("kOld", doc = "invoice.pdf", hash = "hA", p = payload(copies = 2))
        val otherDoc = rec("kOther", doc = "invoice.pdf", hash = "hB", p = payload(copies = 7))
        val basis = RetryGatePolicy.basis(cache(success), otherDoc, "p1")
        assertEquals(null, basis.gateKey) // no evidence, allow
        assertEquals(2, basis.payload!!.copies) // the cached send's own settings, not the other document's
    }

    @Test fun sameDocumentWithDifferentSettingsStillPairs() {
        // Same document, different settings = a different key, and it is still the job being retried.
        val success = rec("kOld", hash = "hA", p = payload(copies = 1))
        val failed = rec("kNew", hash = "hA", p = payload(copies = 4))
        assertEquals("kNew", RetryGatePolicy.basis(cache(success), failed, "p1").gateKey)
    }

    @Test fun anAttemptOnAnotherPrinterIsNotPaired() {
        val basis = RetryGatePolicy.basis(cache(rec("kOld")), rec("kX", printer = "p2"), "p1")
        assertEquals(null, basis.gateKey)
    }

    @Test fun noCacheForThePrinterMeansNothingToGateAndNoPayload() {
        assertEquals(RetryBasis(null, null), RetryGatePolicy.basis(null, rec("k"), "p1"))
        assertEquals(RetryBasis(null, null), RetryGatePolicy.basis(cache(rec("k", printer = "p2")), rec("k", printer = "p2"), "p1"))
        assertEquals(RetryBasis(null, null), RetryGatePolicy.basis(cache(rec("k")), rec("k"), null))
    }

    @Test fun cachedBytesMustMatchTheCacheRecord() {
        val c = cache(rec("k"), sha = "abc")
        assertTrue(RetryGatePolicy.cacheMatches(c, "abc"))
        assertFalse(RetryGatePolicy.cacheMatches(c, "zzz"))
        assertFalse(RetryGatePolicy.cacheMatches(c, null))
    }

    @Test fun uncertainFailedAttemptStillAsksEvenWhenTheSuccessKeyIsCompleted() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        journal.begin("kOld", "p1"); journal.markSending("kOld"); journal.markAccepted("kOld"); journal.markCompletedConfirmed("kOld", "printer reported job completed")
        journal.begin("kNew", "p1"); journal.markSending("kNew"); journal.markUncertain("kNew", "dropped")
        val basis = RetryGatePolicy.basis(cache(rec("kOld")), rec("kNew", p = payload(copies = 3)), "p1")
        assertEquals(RetryGate.DecisionRequired("kNew"), RetryGatePolicy.gateFor(basis.gateKey, basis.gateKey?.let { journal.get(it) }))
    }

    // ---- reprint payload: matching and differing ----

    @Test fun reprintUsesTheOriginalPayloadWhenRemembered() {
        val original = payload(copies = 3, quality = PrintQuality.HIGH)
        val defaults = payload(copies = 1, quality = PrintQuality.DRAFT)
        assertEquals(original, RetryGatePolicy.reprintPayload(original, defaults))
    }

    @Test fun reprintFallsBackToPrinterDefaultsWhenNothingRemembered() {
        val defaults = payload(copies = 1)
        assertEquals(defaults, RetryGatePolicy.reprintPayload(null, defaults))
    }

    @Test fun aReplayedRetryGetsItsOwnTraceId() {
        val original = payload(copies = 2).copy(requestTraceId = "submit-old")
        assertEquals("", RetryGatePolicy.reprintPayload(original, payload()).requestTraceId)
        assertEquals("", RetryGatePolicy.reprintPayload(null, payload().copy(requestTraceId = "submit-old")).requestTraceId)
    }

    @Test fun aReplayedRetryKeepsEverythingElseTheOriginalSent() {
        val original = payload(copies = 3, quality = PrintQuality.HIGH).copy(requestTraceId = "submit-old")
        val replayed = RetryGatePolicy.reprintPayload(original, payload())
        assertEquals(original.copy(requestTraceId = ""), replayed)
    }

    @Test fun differingPayloadIsNotSilentlyReplacedByDefaults() {
        val original = payload(copies = 2)
        val defaults = payload(copies = 1)
        assertFalse(RetryGatePolicy.reprintPayload(original, defaults) == defaults)
    }

    // ---- page range ----

    @Test fun pageRangedOriginalRetriedKeepsItsRange() {
        val original = payload(range = "3-5")
        val replayed = RetryGatePolicy.reprintPayload(original, payload(range = "All"))
        assertEquals("3-5", replayed.pageRange)
        assertEquals("3-5", RetryGatePolicy.reprintPageRange(original.pageRange))
    }

    @Test fun locallyFilteredOriginalReplaysAllBecauseTheCachedBytesAreAlreadyFiltered() {
        // effectivePageRange() stores "All" when the sent file was pre-filtered to the selection.
        assertEquals("All", RetryGatePolicy.reprintPageRange("All"))
    }

    @Test fun unknownOrBlankRangeMeansAll() {
        assertEquals("All", RetryGatePolicy.reprintPageRange(null))
        assertEquals("All", RetryGatePolicy.reprintPageRange("  "))
    }

    // ---- uncertain original must not create a new failed-job row ----

    @Test fun interruptedRefusalIsNotRecordedAsAFailedJob() {
        assertFalse(RetryGatePolicy.shouldRecordFailedJob(InterruptedSendException("k1", RetryGatePolicy.DECISION_MESSAGE)))
    }

    @Test fun ordinaryFailuresAreStillRecorded() {
        assertTrue(RetryGatePolicy.shouldRecordFailedJob(IllegalStateException("boom")))
        assertTrue(RetryGatePolicy.shouldRecordFailedJob(java.net.ConnectException("refused")))
    }

    // ---- the journal really drives the gate end to end (production journal, in-memory store) ----

    @Test fun journalUncertainEntryProducesDecisionRequiredThenClearAfterResendAll() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        journal.begin("k1", "p1")
        journal.markSending("k1")
        journal.markUncertain("k1", "socket dropped")
        assertEquals(RetryGate.DecisionRequired("k1"), RetryGatePolicy.gateFor("k1", journal.get("k1")))
        assertTrue(journal.resolveInterrupted("k1", InterruptedChoice.ResendAll))
        assertEquals(RetryGate.Clear, RetryGatePolicy.gateFor("k1", journal.get("k1")))
    }

    @Test fun journalAcceptedEntryBlocksRetry() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        journal.begin("k1", "p1"); journal.markSending("k1"); journal.markAccepted("k1")
        assertTrue(RetryGatePolicy.gateFor("k1", journal.get("k1")) is RetryGate.Blocked)
    }
}
