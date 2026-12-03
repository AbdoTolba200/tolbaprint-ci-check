package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun b3Printer(
    id: String,
    collate: Boolean? = null,
    finishings: List<String>? = null,
    trays: List<ReportedTray> = emptyList()
) = PrinterSnapshot(
    printerId = id,
    displayName = "Printer $id",
    protocol = "IPP",
    reachable = true,
    operationalState = "IDLE",
    trays = trays,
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

/** 30.2: collation, finishing and paper weight are hard constraints only when the printer said no. */
class Row30_2HardConstraintsTest {
    @Test fun printerThatSaysNoCollateIsRejectedAndUnknownIsOnlyAWarning() {
        val needs = JobNeeds(pages = 4, collate = true)
        val decision = PrintDecisionEngine.decide(needs, listOf(b3Printer("no", collate = false), b3Printer("unk", collate = null)))
        assertEquals("unk", decision.chosenPrinterId)
        assertTrue(decision.rejected.single().blockers.any { it.code == "COLLATE_UNSUPPORTED" })
        assertTrue(decision.warnings.any { it.code == "COLLATE_UNCONFIRMED" })
    }

    @Test fun finishingTheListLacksRejectsAndNoListIsOnlyAWarning() {
        val needs = JobNeeds(pages = 4, finishing = "staple")
        val decision = PrintDecisionEngine.decide(
            needs, listOf(b3Printer("lacks", finishings = listOf("punch")), b3Printer("silent", finishings = null))
        )
        assertEquals("silent", decision.chosenPrinterId)
        assertTrue(decision.rejected.single().blockers.any { it.code == "FINISHING_UNSUPPORTED" })
        assertTrue(decision.warnings.any { it.code == "FINISHING_UNCONFIRMED" })
    }

    @Test fun weightRejectsOnlyWhenEveryTrayReportedAndNoneMatches() {
        val needs = JobNeeds(pages = 2, mediaWeightGsm = 200)
        val light = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaWeightGsm = 80))
        val mixed = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaWeightGsm = 80), ReportedTray(id = "t2", name = "Tray 2"))
        val rejected = PrintDecisionEngine.decide(needs, listOf(b3Printer("a", trays = light)))
        assertNull(rejected.chosenPrinterId)
        assertTrue(rejected.rejected.single().blockers.any { it.code == "WEIGHT_UNSUPPORTED" })
        val kept = PrintDecisionEngine.decide(needs, listOf(b3Printer("b", trays = mixed)))
        assertEquals("b", kept.chosenPrinterId)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row29_3And31_1PrinterIdentityAndTrayKindTest {
    @Test fun identityComesFromTheStoredDeviceWithItsSourceAndNothingIsInvented() {
        val withCatalog = PrintDecisionInputs.snapshot(
            PrinterDevice(name = "p", ip = "10.0.0.2", brandHint = "HP", catalogModelName = "LaserJet 400", modelHint = "x")
        )
        assertEquals("HP", withCatalog.manufacturer)
        assertEquals("LaserJet 400", withCatalog.model)
        assertEquals("catalog", withCatalog.modelSource)
        assertNull(withCatalog.firmware)
        assertNull(withCatalog.accessories)
        val hintOnly = PrintDecisionInputs.snapshot(PrinterDevice(name = "p", ip = "10.0.0.2", modelHint = "M404"))
        assertEquals("hint", hintOnly.modelSource)
        val bare = PrintDecisionInputs.snapshot(PrinterDevice(name = "p", ip = "10.0.0.2"))
        assertNull(bare.model)
        assertEquals("", bare.modelSource)
    }

    @Test fun trayKindComesFromTheReportedLabelOnly() {
        assertEquals(TrayKind.CASSETTE, PrintTrayKinds.classify("Tray 2"))
        assertEquals(TrayKind.MANUAL_FEED, PrintTrayKinds.classify("Manual Feed"))
        assertEquals(TrayKind.BYPASS, PrintTrayKinds.classify("Bypass Tray"))
        assertEquals(TrayKind.BYPASS, PrintTrayKinds.classify("MP tray"))
        assertEquals(TrayKind.ROLL, PrintTrayKinds.classify("Roll 1"))
        assertEquals(TrayKind.UNKNOWN, PrintTrayKinds.classify("main"))
        assertEquals(TrayKind.UNKNOWN, PrintTrayKinds.classify(""))
    }

    @Test fun trayKindAndWeightReachTheSnapshotAndAbsentWeightStaysNull() {
        val json = """[{"source":"Manual Feed","state":"READY","mediaWeightGsm":120},{"source":"Tray 1","state":"READY"}]"""
        val snap = PrintDecisionInputs.snapshot(PrinterDevice(name = "p", ip = "10.0.0.2", trayStatusJson = json))
        val manual = snap.trays.first { it.id == "Manual Feed" }
        assertEquals(TrayKind.MANUAL_FEED, manual.kind)
        assertEquals(120, manual.mediaWeightGsm)
        assertNull(snap.trays.first { it.id == "Tray 1" }.mediaWeightGsm)
    }
}

/** 18.1: the paper type picks the user's own price for that type; another type's price is never borrowed. */
class Row18_1PaperTypeCostTest {
    private fun input(type: String?) = PrintCostEstimator.Input(
        pages = 10, copies = 1, sheets = 10, currency = "EGP",
        paperCostPerSheet = 1.0, paperType = type,
        paperCostByType = mapOf("Glossy" to 3.0)
    )

    @Test fun glossyUsesTheGlossyPrice() {
        val r = PrintCostEstimator.estimate(input("glossy"))!!
        assertEquals(30.0, r.total, 0.0001)
        assertEquals(PrintCostEstimator.Basis.USER_DEFINED, r.basis)
    }

    @Test fun anotherTypeFallsBackToTheGenericPriceNotToGlossy() {
        assertEquals(10.0, PrintCostEstimator.estimate(input("Plain"))!!.total, 0.0001)
    }

    @Test fun noGenericPriceAndNoEntryForTheTypeGivesNoEstimate() {
        val i = input("Plain").copy(paperCostPerSheet = null)
        assertNull(PrintCostEstimator.estimate(i))
    }
}

/** 32.2 and 32.4: blank pages, N-up, and colour that was never counted is not "no colour". */
class Row32_2BlankPagesAndNupTest {
    @Test fun blankPagesAreSuggestedForSkippingOnlyWhenCounted() {
        val counted = DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 5, blankPages = 2))
        assertTrue(counted.any { it.code == "SUGGEST_SKIP_BLANK" })
        val unchecked = DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 5))
        assertFalse(unchecked.any { it.code == "SUGGEST_SKIP_BLANK" })
    }

    @Test fun nUpIsSuggestedForLongTextDocumentsOnly() {
        assertTrue(DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 12)).any { it.code == "SUGGEST_NUP" })
        assertFalse(DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 3)).any { it.code == "SUGGEST_NUP" })
        assertFalse(DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 12, scannedPages = 4)).any { it.code == "SUGGEST_NUP" })
    }

    @Test fun unknownColourIsNotSuggestedAsDraft() {
        assertFalse(DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 5, colourPages = null)).any { it.code == "SUGGEST_DRAFT" })
        assertTrue(DocumentJobPlanner.recommendations(DocumentFacts(totalPages = 5, colourPages = 0)).any { it.code == "SUGGEST_DRAFT" })
    }
}

/** 33.6: audit entries outlive the process and automatic decisions are recorded too. */
@RunWith(RobolectricTestRunner::class)
class Row33_6AuditPersistenceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun healthControllerWritesItsAuditToTheStoreAndANewStoreReadsItBack() {
        val file: File = tmp.newFile("audit.jsonl")
        val queue = PrintJobQueue(clock = { 1_000L })
        val controller = PrintQueueHealthController(clock = { 1_000L }, auditStore = FileQueueAuditStore(file))
        val previous = queue.snapshot()
        queue.enqueue("job-1", "p1")
        val report = controller.observe(previous, queue.snapshot(), noProgressAfterMs = 60_000L)
        assertEquals(true, report.auditPersisted)
        val reloaded = FileQueueAuditStore(file).load()
        assertEquals(listOf("ENQUEUED"), reloaded.map { it.kind })
        assertEquals("job-1", reloaded.single().jobId)
    }

    @Test fun noStoreMeansNullNotTrue() {
        val controller = PrintQueueHealthController(clock = { 1_000L })
        assertNull(controller.observe(emptyList(), emptyList(), 60_000L).auditPersisted)
    }

    @Test fun theFileIsCappedAndKeepsTheNewestEntries() {
        val store = FileQueueAuditStore(tmp.newFile("cap.jsonl"), maxEntries = 3)
        (1..5).forEach { store.append(listOf(PrintQueueHealth.AuditEntry(it.toLong(), "j$it", "STATE", "x"))) }
        assertEquals(listOf("j3", "j4", "j5"), store.load().map { it.jobId })
    }

    @Test fun anAutomaticDecisionBecomesAnAuditEntry() {
        val plan = PrintOrchestrator.plan(JobNeeds(pages = 2), listOf(b3Printer("a")))
        val entry = QueueAudit.decision(5L, "job-9", plan)
        assertEquals("DECISION", entry.kind)
        assertTrue(entry.detail.contains("chosen=a"))
    }
}

/** 34.3 and 34.14: evidence intake from the journal and, when it is bound to this job, the printer. */
class Row34_14CollectEvidenceTest {
    private val planner = PrintRecoveryPlanner

    @Test fun withoutAPrinterReportTheGapIsSaidAndOnlyTheJournalIsUsed() {
        val e = planner.collectEvidence(1, 4, lastSubmittedUnit = 3, lastAcceptedUnit = 3, lastConfirmedUnit = 1, printer = null, originJobId = "j")
        assertEquals(listOf("journal"), e.sources)
        assertTrue(e.gaps.isNotEmpty())
        assertTrue(e.originalMayStillBeRunning)
    }

    @Test fun aReportForAnotherJobIsNotUsedToConfirmUnits() {
        val report = PrintRecoveryPlanner.PrinterJobReport(state = PrintRecoveryPlanner.ReportedJobState.COMPLETED, completedUnits = 4, originJobId = "other")
        val e = planner.collectEvidence(1, 4, 3, 3, 1, printer = report, originJobId = "j")
        assertEquals(listOf("journal"), e.sources)
        assertTrue(e.originalMayStillBeRunning)
        assertEquals(1, e.units.count { it.state == PrintRecoveryPlanner.UnitState.CONFIRMED })
    }

    @Test fun aBoundProcessingReportConfirmsExactlyTheUnitsItCountsAndKeepsTheOriginalRunning() {
        val report = PrintRecoveryPlanner.PrinterJobReport(
            state = PrintRecoveryPlanner.ReportedJobState.PROCESSING, completedUnits = 2, reportedAtMs = 5L, originJobId = "j"
        )
        val e = planner.collectEvidence(1, 4, 3, 3, 1, printer = report, originJobId = "j")
        assertEquals(listOf("journal", "printer"), e.sources)
        assertEquals(2, e.units.count { it.state == PrintRecoveryPlanner.UnitState.CONFIRMED })
        assertTrue(e.originalMayStillBeRunning)
    }
}
