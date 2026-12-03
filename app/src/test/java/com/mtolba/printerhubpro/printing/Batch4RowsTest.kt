package com.mtolba.printerhubpro.printing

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

private fun b4Printer(
    id: String,
    sizes: List<String>? = listOf("iso_a4_210x297mm"),
    dpi: List<Int>? = null,
    queued: Int? = 0,
    state: String = "IDLE"
) = PrinterSnapshot(
    printerId = id,
    displayName = "Printer $id",
    protocol = "IPP",
    reachable = true,
    operationalState = state,
    trays = listOf(ReportedTray(id = "t1", name = "Tray 1", mediaSize = "iso_a4_210x297mm", levelPercent = 60)),
    supportedMediaSizes = sizes,
    supportedMediaTypes = listOf("stationery"),
    supportsColor = true,
    supportsDuplex = true,
    queuedJobs = queued,
    stateSource = "ipp",
    capabilitySource = "ipp",
    snapshotAgeSeconds = 5,
    supportedResolutionsDpi = dpi
)

/** 29.2 and 30.2: every page size in the document is checked; orientation never rejects a printer. */
class Row29_2PageSizesAndOrientationTest {
    @Test fun aPageSizeTheListLacksRejectsThePrinter() {
        val needs = JobNeeds(pages = 4, pageSizes = listOf("A4", "A5"))
        val d = PrintDecisionEngine.decide(needs, listOf(b4Printer("a4only")))
        assertNull(d.chosenPrinterId)
        assertTrue(d.rejected.single().blockers.any { it.code == "PAGE_SIZE_UNSUPPORTED" })
    }

    @Test fun mixedSizesThePrinterAllListsAreAWarningNotARejection() {
        val needs = JobNeeds(pages = 4, pageSizes = listOf("A4", "A5"))
        val d = PrintDecisionEngine.decide(needs, listOf(b4Printer("both", sizes = listOf("iso_a4_210x297mm", "iso_a5_148x210mm"))))
        assertEquals("both", d.chosenPrinterId)
        assertTrue(d.warnings.any { it.code == "MIXED_PAGE_SIZES" })
    }

    @Test fun orientationIsRecordedAndNeverARejection() {
        val needs = JobNeeds(pages = 2, orientation = "landscape")
        val plan = PrintOrchestrator.plan(needs, listOf(b4Printer("a")))
        assertEquals("a", plan.decision.chosenPrinterId)
        assertTrue(plan.record.first().contains("orientation=landscape"))
    }
}

/** 30.2: resolution is a hard constraint only when the printer reported its resolutions. */
@RunWith(RobolectricTestRunner::class)
class Row30_2ResolutionTest {
    @Test fun belowTheNeededDpiRejectsAndUnreportedOnlyWarns() {
        val needs = JobNeeds(pages = 2, minDpi = 1200)
        val d = PrintDecisionEngine.decide(needs, listOf(b4Printer("low", dpi = listOf(300, 600)), b4Printer("silent", dpi = null)))
        assertEquals("silent", d.chosenPrinterId)
        assertTrue(d.rejected.single().blockers.any { it.code == "RESOLUTION_UNSUPPORTED" })
        assertTrue(d.warnings.any { it.code == "RESOLUTION_UNCONFIRMED" })
    }

    @Test fun storedResolutionTextIsParsedAndBlankIsNull() {
        assertEquals(listOf(600, 1200), PrintDecisionInputs.parseDpi("600x600dpi, 1200"))
        assertNull(PrintDecisionInputs.parseDpi(""))
        assertNull(PrintDecisionInputs.parseDpi("unknown"))
    }
}

/** 38.4 and 30.8: a busy chosen printer gets a compatible free alternative, with the policy respected. */
class Row38_4BusyPrinterAlternativeTest {
    @Test fun aBusyPrinterTheUserPickedIsNeverSwitchedEvenUnderThePolicy() {
        val r = PrintPlanService.build(
            needs = JobNeeds(pages = 3),
            documentClass = "report",
            printers = listOf(b4Printer("a", queued = 5, state = "PROCESSING"), b4Printer("b")),
            policy = DecisionPolicy(allowAutoSwitchWhenBusy = true),
            userChosenPrinterId = "a"
        )
        val alt = assertNotNull(r.busyAlternative).let { r.busyAlternative!! }
        assertEquals("b", alt.printerId)
        assertTrue(alt.textAr.contains("Printer a") && alt.textAr.contains("Printer b"))
        assertFalse(alt.switchAutomatically)
    }

    @Test fun noBusyPrinterMeansNoAlternativeLine() {
        val r = PrintPlanService.build(JobNeeds(pages = 3), "report", listOf(b4Printer("a"), b4Printer("b")))
        assertNull(r.busyAlternative)
    }

    @Test fun anAlternativeThatCannotTakeTheJobIsNotOffered() {
        val r = PrintPlanService.build(
            needs = JobNeeds(pages = 3, mediaSize = "A4"),
            documentClass = "report",
            printers = listOf(b4Printer("a", queued = 5, state = "PROCESSING"), b4Printer("b", sizes = listOf("iso_a3_297x420mm"))),
            userChosenPrinterId = "a"
        )
        assertNull(r.busyAlternative)
    }
}

/** 30.9: automatic movement needs the policy and a job that was never sent or provably failed. */
class Row30_9MoveOnlyWhenNotSentTest {
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })

    @Test fun preparedAndProvablyFailedMayMoveUnderThePolicy() {
        val j = journal()
        j.begin("prep", "p1")
        assertTrue(PrintPlanService.mayMoveAutomatically(true, j.get("prep")))
        j.begin("failed", "p1"); j.markSending("failed"); j.markFailed("failed", "refused")
        assertTrue(PrintPlanService.mayMoveAutomatically(true, j.get("failed")))
        assertTrue(PrintPlanService.mayMoveAutomatically(true, null))
    }

    @Test fun sendingAcceptedAndUncertainJobsNeverMove() {
        val j = journal()
        j.begin("sending", "p1"); j.markSending("sending")
        assertFalse(PrintPlanService.mayMoveAutomatically(true, j.get("sending")))
        j.begin("accepted", "p1"); j.markSending("accepted"); j.markAccepted("accepted")
        assertFalse(PrintPlanService.mayMoveAutomatically(true, j.get("accepted")))
        j.begin("uncertain", "p1"); j.markSending("uncertain"); j.markUncertain("uncertain", "lost")
        assertFalse(PrintPlanService.mayMoveAutomatically(true, j.get("uncertain")))
    }

    @Test fun withoutThePolicyNothingMovesEvenWhenNotSent() {
        assertFalse(PrintPlanService.mayMoveAutomatically(false, null))
    }
}

/** 30.11: pools keep ids only, survive a restart, and never lose a member silently. */
@RunWith(RobolectricTestRunner::class)
class Row30_11PoolPersistenceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aPoolSurvivesANewStoreOnTheSameFile() {
        val file = tmp.newFile("pools.json")
        assertTrue(PrinterPools(FilePoolStore(file)).define("office", listOf("a", "b")))
        assertEquals(listOf("a", "b"), PrinterPools(FilePoolStore(file)).members("office"))
    }

    @Test fun aMemberThatIsNoLongerKnownIsReportedMissingNotDropped() {
        val pools = PrinterPools(InMemoryPoolStore())
        pools.define("office", listOf("a", "gone"))
        val resolved = pools.resolve("office", listOf(b4Printer("a")))!!
        assertEquals(listOf("gone"), resolved.missing)
        assertEquals(listOf("a"), resolved.pool.members.map { it.printerId })
    }

    @Test fun candidatesKeepEachMembersOwnIdentityAndBlockers() {
        val pools = PrinterPools(InMemoryPoolStore())
        pools.define("office", listOf("a", "b"))
        val resolved = pools.resolve("office", listOf(b4Printer("a"), b4Printer("b", sizes = listOf("iso_a3_297x420mm"))))!!
        val out = PrintOrchestrator.poolCandidates(resolved.pool, JobNeeds(pages = 1, mediaSize = "A4"))
        assertEquals(setOf("a", "b"), out.map { it.printerId }.toSet())
        assertTrue(out.first { it.printerId == "b" }.blockers.isNotEmpty())
        assertTrue(out.first { it.printerId == "a" }.blockers.isEmpty())
    }

    @Test fun blankIdOrEmptyMembersAreRefused() {
        val pools = PrinterPools(InMemoryPoolStore())
        assertFalse(pools.define("", listOf("a")))
        assertFalse(pools.define("x", emptyList()))
        assertNull(pools.resolve("missing", emptyList()))
    }
}
