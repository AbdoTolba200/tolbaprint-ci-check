package com.mtolba.printerhubpro.printing

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private typealias S = PrintRecoveryPlanner.UnitState

private fun rowPrinter(
    id: String,
    reasons: List<String> = emptyList(),
    collate: Boolean? = null,
    finishings: List<String>? = null
) = PrinterSnapshot(
    printerId = id,
    displayName = "Printer $id",
    protocol = "IPP",
    reachable = true,
    operationalState = "IDLE",
    stateReasons = reasons,
    trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
    supportedMediaSizes = listOf("iso_a4_210x297mm"),
    supportedMediaTypes = listOf("stationery"),
    supportsColor = true,
    supportsDuplex = true,
    queuedJobs = 0,
    stateSource = "ipp",
    capabilitySource = "ipp",
    snapshotAgeSeconds = 5,
    supportsCollate = collate,
    supportedFinishings = finishings
)

/** One unit per document page per copy, sequence = copy * pages + page, bound to [jobId]. */
private fun rowUnits(jobId: String, pages: Int, copies: Int, stateOf: (Int) -> S) =
    (0 until copies * pages).map { seq ->
        PrintRecoveryPlanner.UnitProgress(
            key = PrintRecoveryPlanner.UnitKey(copyIndex = seq / pages, pageIndex = seq % pages, sequenceIndex = seq),
            state = stateOf(seq),
            evidence = "ipp-job-state",
            originJobId = jobId
        )
    }

private fun rowPlan(
    jobId: String,
    needs: JobNeeds,
    progress: List<PrintRecoveryPlanner.UnitProgress>,
    candidates: List<PrinterSnapshot>,
    mayStillRun: Boolean = false,
    policy: PrintRecoveryPlanner.Policy = PrintRecoveryPlanner.Policy()
) = PrintRecoveryPlanner.plan(
    jobId = jobId, needs = needs, progress = progress, originalPrinterId = "p1",
    originalMayStillBeRunning = mayStillRun, candidates = candidates, policy = policy
)

/** 38.9: stopped mid-copy, between two copies, and mid-duplex. */
class Row38_9CopyAwareRecoveryTest {
    @Test fun stoppedInTheMiddleOfACopyKeepsTheFinishedCopyAndSplitsOnlyWithApproval() {
        val needs = JobNeeds(pages = 3, copies = 3, mediaSize = "A4")
        val progress = rowUnits("j9a", 3, 3) { if (it <= 3) S.CONFIRMED else S.NOT_STARTED }
        val plan = rowPlan("j9a", needs, progress, listOf(rowPrinter("p1", reasons = listOf("media-jam")), rowPrinter("p2")))
        assertEquals(1, plan.copiesCompleted)
        assertEquals((4..8).toList(), plan.toResend.map { it.sequenceIndex })
        assertEquals("p2", plan.targetPrinterId)
        assertTrue(plan.reasons.any { it.code == "COPY_SPLIT" })
        assertTrue(plan.needsUserApproval)
        assertTrue(plan.orderPreserved)
    }

    @Test fun stoppedBetweenTwoCopiesIsNotASplit() {
        val needs = JobNeeds(pages = 3, copies = 3, mediaSize = "A4")
        val progress = rowUnits("j9b", 3, 3) { if (it <= 2) S.CONFIRMED else S.NOT_STARTED }
        val plan = rowPlan("j9b", needs, progress, listOf(rowPrinter("p1", reasons = listOf("media-jam")), rowPrinter("p2")))
        assertEquals(1, plan.copiesCompleted)
        assertEquals(listOf(1, 2), plan.copiesUntouched)
        assertEquals((3..8).toList(), plan.toResend.map { it.sequenceIndex })
        assertFalse(plan.reasons.any { it.code == "COPY_SPLIT" })
    }

    @Test fun stoppedInTheMiddleOfADuplexSheetDoesNotResendTheUncertainSide() {
        val needs = JobNeeds(pages = 4, copies = 2, wantsDuplex = true)
        val progress = rowUnits("j9c", 4, 2) {
            when {
                it <= 1 -> S.CONFIRMED
                it == 2 -> S.UNKNOWN
                else -> S.NOT_STARTED
            }
        }
        val plan = rowPlan("j9c", needs, progress, listOf(rowPrinter("p1")))
        assertEquals(listOf(2), plan.unknown.map { it.sequenceIndex })
        assertEquals((3..7).toList(), plan.toResend.map { it.sequenceIndex })
        assertTrue(plan.duplicateRisk)
        assertTrue(plan.orderPreserved)
    }
}

/** 38.10 and 34.22: confirmed pages are never resent, an unconfirmed page is never resent automatically. */
class Row38_10NoDuplicateRecoveryTest {
    @Test fun confirmedAndUnknownUnitsAreNeverInTheResendList() {
        val needs = JobNeeds(pages = 5, mediaSize = "A4")
        val progress = rowUnits("j10", 5, 1) {
            when (it) { 0, 1 -> S.CONFIRMED; 2 -> S.SUBMITTED; 3 -> S.ACCEPTED; else -> S.NOT_STARTED }
        }
        val plan = rowPlan("j10", needs, progress, listOf(rowPrinter("p1")), policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true))
        val resend = plan.toResend.map { it.sequenceIndex }.toSet()
        assertTrue(resend.none { it in setOf(0, 1, 2, 3) })
        assertEquals(setOf(4), resend)
        assertEquals(listOf(2, 3), plan.unknown.map { it.sequenceIndex })
        assertFalse(plan.autoContinueAllowed)
    }

    @Test fun row34_22TheUserIsToldAboutTheDuplicateRiskBeforeAnyReprint() {
        val needs = JobNeeds(pages = 3, mediaSize = "A4")
        val progress = rowUnits("j34_22", 3, 1) { if (it == 1) S.UNKNOWN else if (it == 0) S.CONFIRMED else S.NOT_STARTED }
        val plan = rowPlan("j34_22", needs, progress, listOf(rowPrinter("p1")))
        val reason = plan.reasons.first { it.code == "UNKNOWN_UNITS" }
        assertTrue(reason.textAr.contains("مكررة"))
        assertTrue(plan.needsUserApproval)
    }
}

/** 38.11 and 34.24: connection lost after the printer accepted the job; the whole job is not sent again. */
class Row38_11UncertainOriginalJobTest {
    @Test fun plannerStartsNothingAutomaticallyWhileTheOriginalMayStillRun() {
        val needs = JobNeeds(pages = 3, mediaSize = "A4")
        val progress = rowUnits("j11", 3, 1) { if (it == 0) S.ACCEPTED else S.NOT_STARTED }
        val plan = rowPlan(
            "j11", needs, progress, listOf(rowPrinter("p1"), rowPrinter("p2")),
            mayStillRun = true, policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true)
        )
        assertTrue(plan.reasons.any { it.code == "ORIGINAL_UNCONFIRMED" })
        assertFalse(plan.autoContinueAllowed)
        assertTrue(plan.needsUserApproval)
        assertEquals(listOf(0), plan.unknown.map { it.sequenceIndex })
    }

    @Test fun journalTreatsAnUncertainSendAsNeedingTheUserNotAsAFreshJob() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })
        assertTrue(journal.begin("k", "p1") is BeginDecision.Proceed)
        journal.markSending("k")
        journal.markUncertain("k", "connection lost after accept")
        assertTrue(journal.begin("k", "p1") is BeginDecision.NeedsUserConfirmation)
    }
}

/** 34.5: checkpoints are durable: a new process reads the same progress back. */
@RunWith(RobolectricTestRunner::class) // real org.json for the file store
class Row34_5CheckpointDurabilityTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun confirmedProgressSurvivesANewProcessReadingTheSameFile() {
        val file = tmp.newFile("cp.json")
        val first = JobCheckpointJournal(FileCheckpointStore(file), { 1_000L })
        first.begin("k", "p1")
        assertTrue(first.setPlan("k", copies = 2, pagesPerCopy = 3))
        first.recordUnitSubmitted("k", 1, 2)
        first.recordUnitAccepted("k", 1, 2)
        first.recordUnitConfirmed("k", 1, 2)
        val second = JobCheckpointJournal(FileCheckpointStore(file), { 2_000L })
        val progress = second.progressOf("k")!!
        assertEquals(2, progress.lastConfirmedUnit)
        assertEquals(6, progress.totalUnits)
    }
}

/** 34.26-34.28 and 34.11: a replacement printer that cannot confirm collation or finishing stops auto continue. */
class Row34_26CollateFinishingMismatchTest {
    private val progress = rowUnits("j26", 2, 1) { S.NOT_STARTED }
    private val jam = rowPrinter("p1", reasons = listOf("media-jam"))

    @Test fun unconfirmedCollationIsAMaterialMismatch() {
        val needs = JobNeeds(pages = 2, collate = true)
        val plan = rowPlan("j26", needs, progress, listOf(jam, rowPrinter("p2", collate = null)))
        assertTrue(plan.mismatches.any { it.setting == "collate" && it.material })
        assertTrue(plan.reasons.any { it.code == "SETTING_MISMATCH_COLLATE" })
        assertTrue(plan.needsUserApproval)
    }

    @Test fun confirmedCollationIsNoMismatch() {
        val needs = JobNeeds(pages = 2, collate = true)
        val plan = rowPlan("j26", needs, progress, listOf(jam, rowPrinter("p2", collate = true)))
        assertTrue(plan.mismatches.none { it.setting == "collate" })
    }

    @Test fun finishingTheReplacementDoesNotReportIsAMismatchAndOneItReportsIsNot() {
        val needs = JobNeeds(pages = 2, finishing = "staple")
        val without = rowPlan("j26", needs, progress, listOf(jam, rowPrinter("p2")))
        assertTrue(without.mismatches.any { it.setting == "finishing" && it.material })
        val with = rowPlan("j26", needs, progress, listOf(jam, rowPrinter("p2", finishings = listOf("staple"))))
        assertTrue(with.mismatches.none { it.setting == "finishing" })
    }
}

/** 38.14: concurrent begins on one job key start exactly one send. */
class Row38_14ConcurrentJobsTest {
    @Test fun eightThreadsBeginningTheSameJobProduceOneProceed() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })
        val proceeds = AtomicInteger()
        val start = CountDownLatch(1)
        val done = CountDownLatch(8)
        repeat(8) {
            Thread {
                start.await()
                if (journal.begin("same", "p1") is BeginDecision.Proceed) proceeds.incrementAndGet()
                done.countDown()
            }.start()
        }
        start.countDown()
        done.await()
        assertEquals(1, proceeds.get())
    }
}
