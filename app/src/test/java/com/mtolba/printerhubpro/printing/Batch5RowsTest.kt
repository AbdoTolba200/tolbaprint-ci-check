package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun b5Printer(
    id: String,
    edges: Set<String>? = null,
    wait: Long? = null,
    reasons: List<String> = emptyList()
) = PrinterSnapshot(
    printerId = id, displayName = "Printer $id", protocol = "IPP", reachable = true,
    operationalState = "IDLE", stateReasons = reasons,
    trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
    supportedMediaSizes = listOf("iso_a4_210x297mm"), supportedMediaTypes = listOf("stationery"),
    supportsColor = true, supportsDuplex = true, queuedJobs = 0, stateSource = "ipp",
    capabilitySource = "ipp", snapshotAgeSeconds = 5, expectedRemainingMs = wait,
    supportedFlipEdges = edges
)

class Row34_16AlternativeComparisonTest {
    @Test fun eachEligibleAlternativeShowsInkPaperTimeAndCostAndUnknownStaysUnknown() {
        val needs = JobNeeds(pages = 4, mediaSize = "A4")
        val cmp = PrintAlternativeComparison.compare(
            needs, listOf(b5Printer("a", wait = 120_000), b5Printer("b")),
            costInputs = mapOf("a" to PrintCostEstimator.Input(pages = 4, copies = 1, sheets = 4, paperCostPerSheet = 0.5, currency = "EGP"))
        )
        val a = cmp.rows.first { it.printerId == "a" }
        val b = cmp.rows.first { it.printerId == "b" }
        assertEquals(120_000L, a.waitMs)
        assertEquals("EGP", a.costCurrency)
        assertTrue(a.cost != null)
        assertNull(b.waitMs)
        assertNull(b.cost)
        assertEquals(2, cmp.summaryAr.size)
    }
}

class Row34_25RecoveryAuditTest {
    @Test fun approvalAndAlternatePrinterAreRecordedInTheAudit() {
        val needs = JobNeeds(pages = 2, copies = 1, mediaSize = "A4")
        val units = (0 until 2).map {
            PrintRecoveryPlanner.UnitProgress(
                PrintRecoveryPlanner.UnitKey(0, it, it), PrintRecoveryPlanner.UnitState.NOT_STARTED, "ipp", originJobId = "j1"
            )
        }
        val plan = PrintRecoveryPlanner.plan("j1", needs, units, "p1", false, listOf(b5Printer("p2")))
        val audited = PrintRecoveryAudit.record(plan, "paper-jam", PrintRecoveryAudit.Approval.GRANTED)
        assertTrue(audited.audit.contains("userApproval=GRANTED"))
        assertTrue(audited.audit.contains("alternatePrinter=p2"))
        assertTrue(audited.audit.contains("cause=paper-jam"))
        assertTrue(audited.audit.containsAll(plan.audit))
    }
}

class Row29_8PlanJoinTest {
    @Test fun sheetAndOrchestratorPlanAreOneObjectAndConflictsAreNamed() {
        val sheet = PrintPlanBuilder.plan(PrintSettings(printerName = "Printer z", duplex = true), DocumentFacts(totalPages = 2))
        val orch = PrintOrchestrator.plan(JobNeeds(pages = 2, wantsDuplex = true, mediaSize = "A4"), listOf(b5Printer("a")))
        val joined = PrintPlanJoin.join(sheet, orch)
        assertTrue(joined.sheet === sheet && joined.orchestrated === orch)
        assertTrue(joined.conflicts.isNotEmpty())
    }
}

class Row32_1DocumentNeedsBridgeTest {
    @Test fun unknownColourAndMixedSizesStayNullAndNoA4IsInvented() {
        // One adapter for facts -> needs: DocumentJobPlanner.requirementsOf. The second copy that
        // used to live in DocumentNeedsBridge is gone, so this test drives the one production path.
        val n = DocumentJobPlanner.requirementsOf(DocumentFacts(totalPages = 3, pageSizes = listOf("A4", "A3"))).jobNeeds
        assertNull(n.colorContent)
        assertNull(n.mediaSize)
        assertEquals(3, n.pages)
        val none = DocumentJobPlanner.requirementsOf(DocumentFacts(totalPages = 3)).jobNeeds
        assertNull(none.mediaSize)
    }
    @Test fun countedColourAndSingleSizeCarryOver() {
        val n = DocumentJobPlanner.requirementsOf(DocumentFacts(totalPages = 3, pageSizes = listOf("A4"), colourPages = 1)).jobNeeds
        assertEquals(true, n.colorContent)
        assertEquals("A4", n.mediaSize)
    }
}

class Row34_11FlipDirectionTest {
    @Test fun printerThatListsOnlyLongEdgeIsRefusedForShortEdge() {
        val needs = JobNeeds(pages = 2, wantsDuplex = true, flipEdge = "short", mediaSize = "A4")
        val d = PrintDecisionEngine.decide(needs, listOf(b5Printer("a", edges = setOf("long"))))
        assertNull(d.chosenPrinterId)
        assertTrue(d.rejected.single().blockers.any { it.code == "FLIP_EDGE_UNSUPPORTED" })
    }
    @Test fun unreportedEdgesAreUnknownNotRefusedAndRecoveryAsks() {
        val needs = JobNeeds(pages = 2, copies = 1, wantsDuplex = true, flipEdge = "short", mediaSize = "A4")
        assertFalse(PrintDecisionEngine.decide(needs, listOf(b5Printer("a"))).chosenPrinterId == null)
        val units = (0 until 2).map {
            PrintRecoveryPlanner.UnitProgress(PrintRecoveryPlanner.UnitKey(0, it, it), PrintRecoveryPlanner.UnitState.NOT_STARTED, "ipp", originJobId = "j2")
        }
        val plan = PrintRecoveryPlanner.plan("j2", needs, units, "p1", false, listOf(b5Printer("p2")))
        assertTrue(plan.mismatches.any { it.setting == "flip" })
    }
}

class Row33_1QueueRowModelTest {
    @Test fun rowCarriesStatePrinterPriorityCreatedAndProgressAndUnknownIsNull() {
        val job = QueuedJob("j", "p", JobPriority.HIGH, 0, 1, QueuedJobState.RUNNING, enqueuedAtMs = 1000L, startedAtMs = 2000L)
        val row = QueueRowModel.of(job, "Printer p", 1, 4, PrintQueueScheduler.WaitEstimate("j", 0, 5000, FactConfidence.ESTIMATED))
        assertEquals(25, row.progressPercent)
        assertEquals("RUNNING", row.state)
        assertEquals("HIGH", row.priority)
        assertEquals(1000L, row.createdAtMs)
        assertEquals("ESTIMATED", row.estimateConfidence)
        val unk = QueueRowModel.of(job.copy(enqueuedAtMs = null), null, null, null, null)
        assertNull(unk.progressPercent); assertNull(unk.createdAtMs); assertEquals("UNKNOWN", unk.estimateConfidence)
    }
}

/** 38.12: the replacement is a different make and model, and the plan still lists what it cannot confirm. */
class Row38_12DifferentMakeAlternativeTest {
    @Test fun differentManufacturerReplacementCompletesWithPlanAndReportsUnconfirmedSettings() {
        val original = b5Printer("p1", reasons = listOf("media-jam")).copy(manufacturer = "HP", model = "A")
        val other = b5Printer("p2").copy(manufacturer = "Canon", model = "B", supportsDuplex = null)
        val needs = JobNeeds(pages = 2, copies = 1, wantsDuplex = true, mediaSize = "A4")
        val units = (0 until 2).map {
            PrintRecoveryPlanner.UnitProgress(PrintRecoveryPlanner.UnitKey(0, it, it), PrintRecoveryPlanner.UnitState.NOT_STARTED, "ipp", originJobId = "j3")
        }
        val plan = PrintRecoveryPlanner.plan("j3", needs, units, "p1", false, listOf(original, other))
        assertEquals("p2", plan.targetPrinterId)
        assertTrue(plan.mismatches.any { it.setting == "duplex" })
        assertTrue(plan.needsUserApproval)
    }
}
