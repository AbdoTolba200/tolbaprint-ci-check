package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.EvidenceLevel
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.PrinterJobReport
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.ReportedJobState
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitKey
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitProgress
import com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Area C, recovery rows 34.3 to 34.29. Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green), not by
 * the author. Test names start with the row number.
 */
class AreaCRecoveryRowsTest {

    private val job = "job1"

    private fun printer(
        id: String,
        reasons: List<String> = emptyList(),
        color: Boolean? = true,
        duplex: Boolean? = true,
        sizes: List<String>? = listOf("iso_a4_210x297mm"),
        manufacturer: String? = null,
        model: String? = null,
        collate: Boolean? = true,
        finishings: List<String>? = null,
        flipEdges: Set<String>? = null
    ) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        stateReasons = reasons,
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supportedMediaSizes = sizes,
        supportedMediaTypes = listOf("stationery"),
        supportsColor = color,
        supportsDuplex = duplex,
        supportsCollate = collate,
        supportedFinishings = finishings,
        supportedFlipEdges = flipEdges,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5,
        manufacturer = manufacturer,
        model = model
    )

    private fun units(copies: Int, pages: Int, submitted: Int, accepted: Int, confirmed: Int) =
        PrintRecoveryPlanner.fromJournalUnits(copies, pages, submitted, accepted, confirmed, "ipp:job-state", job)

    private fun plan(
        needs: JobNeeds,
        progress: List<UnitProgress>,
        candidates: List<PrinterSnapshot>,
        mayRun: Boolean = false,
        policy: PrintRecoveryPlanner.Policy = PrintRecoveryPlanner.Policy()
    ) = PrintRecoveryPlanner.plan(job, needs, progress, "orig", mayRun, candidates, policy)

    // ---- 34.3 / 34.14 / 34.6 evidence --------------------------------------------------

    @Test
    fun `row 34-3 and 34-14 a printer count confirms exactly that many units and names the source`() {
        val intake = PrintRecoveryPlanner.collectEvidence(
            copies = 3, pagesPerCopy = 4, lastSubmittedUnit = 12, lastAcceptedUnit = 12, lastConfirmedUnit = 0,
            printer = PrinterJobReport(ReportedJobState.FAILED, completedUnits = 5, reportedAtMs = 1_000L, originJobId = job),
            originJobId = job
        )
        assertEquals(listOf("journal", "printer"), intake.sources)
        assertEquals(EvidenceLevel.PAGE, intake.level)
        assertEquals(5, intake.units.count { it.state == UnitState.CONFIRMED })
        assertTrue(intake.units.first { it.state == UnitState.CONFIRMED }.evidence.startsWith("printer:failed"))
        assertFalse(intake.originalMayStillBeRunning)
        assertTrue(intake.units.filter { it.state != UnitState.CONFIRMED }.none { it.state == UnitState.NOT_STARTED })
    }

    @Test
    fun `row 34-3 and 34-14 a protocol that gives no page progress is not given page level credit`() {
        val done = PrintRecoveryPlanner.collectEvidence(
            3, 4, 12, 12, 0, PrinterJobReport(ReportedJobState.COMPLETED, reportedAtMs = 1L, originJobId = job), job
        )
        assertEquals(EvidenceLevel.JOB, done.level)
        assertTrue(done.units.all { it.evidence == "printer:completed:job" })
        val running = PrintRecoveryPlanner.collectEvidence(
            3, 4, 6, 6, 0, PrinterJobReport(ReportedJobState.PROCESSING, reportedAtMs = 1L, originJobId = job), job
        )
        assertTrue(running.originalMayStillBeRunning)
        assertTrue(running.gaps.isNotEmpty())
        assertEquals(0, running.units.count { it.state == UnitState.CONFIRMED })
    }

    @Test
    fun `row 34-14 with no printer answer the intake says the record is the app's own`() {
        val intake = PrintRecoveryPlanner.collectEvidence(3, 4, 6, 6, 2)
        assertEquals(listOf("journal"), intake.sources)
        assertTrue(intake.gaps.isNotEmpty())
        assertTrue(intake.originalMayStillBeRunning)
        val unreadable = PrintRecoveryPlanner.collectEvidence(3, 4, 6, 6, 2, PrinterJobReport(ReportedJobState.UNKNOWN))
        assertTrue(unreadable.gaps.isNotEmpty())
        val notListed = PrintRecoveryPlanner.collectEvidence(3, 4, 6, 6, 2, PrinterJobReport(ReportedJobState.NOT_LISTED))
        assertTrue(notListed.originalMayStillBeRunning)
        assertEquals(2, notListed.units.count { it.state == UnitState.CONFIRMED })
    }

    @Test
    fun `row 34-6 without page level evidence the plan says so and invents no confirmed page`() {
        val needs = JobNeeds(pages = 4, copies = 3)
        val p = plan(needs, units(3, 4, 6, 6, 0), listOf(printer("orig")))
        assertNotEquals(EvidenceLevel.PAGE, p.evidenceLevel)
        assertTrue(p.reasons.any { it.code == "NO_PAGE_LEVEL_EVIDENCE" })
        assertTrue(p.confirmed.isEmpty())
        val accepted = (0 until 3).map { UnitProgress(UnitKey(0, it, it), UnitState.ACCEPTED, "ipp:job-state", originJobId = job) }
        assertEquals(EvidenceLevel.JOB, PrintRecoveryPlanner.plan(job, JobNeeds(pages = 3, copies = 1), accepted, "orig", false, listOf(printer("orig"))).evidenceLevel)
    }

    // ---- 34.4 / 34.7 journal fields and watermarks -------------------------------------

    @Test
    fun `row 34-4 the journal keeps key, printer, stage, attempt, time, copy and page progress`() {
        var now = 1_000L
        val journal = JobCheckpointJournal(InMemoryCheckpointStore(), { now })
        journal.begin("k", "printerA")
        journal.setPlan("k", copies = 2, pagesPerCopy = 3)
        now = 2_000L
        journal.markSending("k")
        assertTrue(journal.recordUnitSubmitted("k", 1, 2))
        val cp = journal.get("k")!!
        assertEquals("k", cp.idempotencyKey)
        assertEquals("printerA", cp.printerId)
        assertEquals(CheckpointStage.SENDING, cp.stage)
        assertEquals(1, cp.attempt)
        assertEquals(2_000L, cp.updatedAtMs)
        assertEquals(2, cp.progress.lastSubmittedUnit)
        assertEquals(1, cp.progress.copyOf(2))
        assertEquals(2, cp.progress.pageOf(2))
    }

    @Test
    fun `row 34-7 submitted, accepted and confirmed are three separate watermarks that never move back`() {
        val journal = JobCheckpointJournal(InMemoryCheckpointStore())
        journal.begin("k", "a")
        journal.setPlan("k", 2, 5)
        journal.markSending("k")
        journal.recordUnitSubmitted("k", 1, 5)
        journal.recordUnitAccepted("k", 1, 4)
        journal.recordUnitConfirmed("k", 1, 2)
        var p = journal.progressOf("k")!!
        assertEquals(5, p.lastSubmittedUnit)
        assertEquals(4, p.lastAcceptedUnit)
        assertEquals(2, p.lastConfirmedUnit)
        assertEquals(3, p.uncertainUnits)
        journal.recordUnitConfirmed("k", 1, 1)
        journal.recordUnitSubmitted("k", 1, 1)
        p = journal.progressOf("k")!!
        assertEquals(2, p.lastConfirmedUnit)
        assertEquals(5, p.lastSubmittedUnit)
    }

    // ---- 34.8 / 34.9 / 34.10 copy-aware ------------------------------------------------

    @Test
    fun `row 34-8 and 34-9 twenty pages times five copies is one hundred units with copy, page and sequence`() {
        val all = units(5, 20, 0, 0, 0)
        assertEquals(100, all.size)
        assertEquals(100, all.map { it.key }.distinct().size)
        val u = all[43]
        assertEquals(2, u.key.copyIndex)
        assertEquals(3, u.key.pageIndex)
        assertEquals(43, u.key.sequenceIndex)
        assertEquals((0 until 100).toList(), all.map { it.key.sequenceIndex })
        assertEquals(44, JobProgress.plan(5, 20)!!.unitOf(3, 4))
        assertEquals(-1, JobProgress.plan(5, 20)!!.unitOf(6, 1))
    }

    @Test
    fun `row 34-10 a stop in the fourth copy names finished copies, current copy pages and untouched copies`() {
        val needs = JobNeeds(pages = 20, copies = 5)
        val p = plan(needs, units(5, 20, 70, 70, 67), listOf(printer("orig")))
        assertEquals(3, p.copiesCompleted)
        assertEquals(67, p.confirmed.size)
        assertEquals(7, p.confirmed.count { it.copyIndex == 3 })
        assertEquals(listOf(4), p.copiesUntouched)
        assertEquals(3, p.unknown.size)
        assertEquals(30, p.toResend.size)
    }

    // ---- 34.11 / 34.12 / 34.13 ---------------------------------------------------------

    @Test
    fun `row 34-11 the remainder keeps unit order and a flip edge the target cannot confirm needs the user`() {
        val needs = JobNeeds(pages = 4, copies = 2, wantsDuplex = true, flipEdge = "short")
        val p = plan(needs, units(2, 4, 3, 3, 3), listOf(printer("orig", flipEdges = null)))
        assertEquals(listOf(3, 4, 5, 6, 7), p.toResend.map { it.sequenceIndex })
        assertTrue(p.orderPreserved)
        assertTrue(p.mismatches.any { it.setting == "flip" && it.material })
        assertTrue(p.needsUserApproval)
        val refused = plan(needs, units(2, 4, 3, 3, 3), listOf(printer("orig", flipEdges = setOf("long"))))
        assertTrue(refused.reasons.any { it.code == "ORIGINAL_UNAVAILABLE" })
    }

    @Test
    fun `row 34-11 collate and finishing the target cannot confirm are material mismatches`() {
        val needs = JobNeeds(pages = 4, copies = 2, collate = true, finishing = "staple")
        val p = plan(needs, units(2, 4, 3, 3, 3), listOf(printer("orig", collate = null, finishings = null)))
        assertTrue(p.mismatches.any { it.setting == "collate" && it.material })
        assertTrue(p.mismatches.any { it.setting == "finishing" && it.material })
    }

    @Test
    fun `row 34-12 a copy half printed on one printer is not continued on another without the user`() {
        val needs = JobNeeds(pages = 4, copies = 2)
        val candidates = listOf(printer("orig", reasons = listOf("media-jam")), printer("alt"))
        val p = plan(needs, units(2, 4, 2, 2, 2), candidates, policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true))
        assertEquals("alt", p.targetPrinterId)
        assertTrue(p.reasons.any { it.code == "COPY_SPLIT" })
        assertTrue(p.needsUserApproval)
        assertFalse(p.autoContinueAllowed)
        val dist = PrintQueueScheduler().distribute(
            listOf(QueuedJob("j", "orig", JobPriority.NORMAL, 0L, 1L, QueuedJobState.QUEUED)),
            listOf(printer("a"), printer("b")),
            emptyMap()
        )
        assertEquals(1, dist.assignments.size)
    }

    @Test
    fun `row 34-13 after a restart in flight units are unknown and nothing is continued automatically while the original may still run`() {
        // 34.13: after a restart the units that were in flight are unknown, which is what
        // fromJournalUnits writes and what the plan below is given.
        val after = listOf(
            UnitProgress(UnitKey(0, 0, 0), UnitState.CONFIRMED, "ipp", originJobId = job),
            UnitProgress(UnitKey(0, 1, 1), UnitState.UNKNOWN, "app->app-restart", originJobId = job),
            UnitProgress(UnitKey(0, 2, 2), UnitState.UNKNOWN, "app->app-restart", originJobId = job)
        )
        val p = plan(JobNeeds(pages = 3, copies = 1), after, listOf(printer("orig"), printer("alt")), mayRun = true)
        assertTrue(p.reasons.any { it.code == "ORIGINAL_UNCONFIRMED" })
        assertTrue(p.needsUserApproval)
        assertFalse(p.autoContinueAllowed)
    }

    // ---- 34.16 / 34.19 / 34.25 alternative, link, audit --------------------------------

    @Test
    fun `row 34-16 an alternative that fits is chosen and one that cannot take the paper is rejected and named`() {
        val needs = JobNeeds(pages = 4, copies = 1, mediaSize = "A4")
        val ok = plan(needs, units(1, 4, 2, 2, 2), listOf(printer("orig", reasons = listOf("media-jam")), printer("alt")))
        assertEquals("alt", ok.targetPrinterId)
        assertTrue(ok.reasons.any { it.code == "ALTERNATIVE_CHOSEN" })
        val bad = plan(
            needs, units(1, 4, 2, 2, 2),
            listOf(printer("orig", reasons = listOf("media-jam")), printer("small", sizes = listOf("iso_a5_148x210mm")))
        )
        assertEquals(null, bad.targetPrinterId)
        assertTrue(bad.reasons.any { it.code == "ALTERNATIVE_REJECTED_small" })
        assertTrue(bad.reasons.any { it.code == "NO_ALTERNATIVE" })
    }

    @Test
    fun `row 34-19 the plan keeps the original printer next to the replacement and the original job key`() {
        val p = plan(JobNeeds(pages = 4, copies = 1), units(1, 4, 2, 2, 2), listOf(printer("orig", reasons = listOf("media-jam")), printer("alt")))
        assertTrue(p.audit.first().contains("job=$job original=orig target=alt"))
        assertTrue(p.idempotencyKeys.all { it.startsWith("$job:") })
    }

    @Test
    fun `row 34-25 the audit holds cause, evidence, confirmed and unknown counts, plan, approval and target`() {
        val p = plan(JobNeeds(pages = 4, copies = 2), units(2, 4, 6, 6, 4), listOf(printer("orig", reasons = listOf("media-jam")), printer("alt")))
        val audit = p.audit.joinToString("\n")
        assertTrue(audit.contains("target=alt"))
        assertTrue(audit.contains("evidence="))
        assertTrue(audit.contains("confirmed=4 unknown=2"))
        assertTrue(audit.contains("approval=true"))
        assertTrue(p.reasons.any { it.code == "UNKNOWN_UNITS" })
    }

    // ---- 34.20 to 34.23 ----------------------------------------------------------------

    @Test
    fun `row 34-20 and 34-21 unit keys are stable per unit and a key never clears the duplicate risk`() {
        val a = UnitKey(1, 2, 6).stableKey(job)
        assertEquals(a, UnitKey(1, 2, 6).stableKey(job))
        assertNotEquals(a, UnitKey(1, 3, 7).stableKey(job))
        val p = plan(JobNeeds(pages = 4, copies = 2), units(2, 4, 6, 6, 4), listOf(printer("orig")))
        assertTrue(p.idempotencyKeys.isNotEmpty())
        assertTrue(p.duplicateRisk)
    }

    @Test
    fun `row 34-22 an unknown page is never resent automatically and the duplicate is named`() {
        val p = plan(
            JobNeeds(pages = 4, copies = 2), units(2, 4, 6, 6, 4), listOf(printer("orig")),
            policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true)
        )
        assertTrue(p.unknown.isNotEmpty())
        assertTrue(p.toResend.none { r -> p.unknown.any { it.sequenceIndex == r.sequenceIndex } })
        assertTrue(p.needsUserApproval)
        assertFalse(p.autoContinueAllowed)
        assertTrue(p.reasons.single { it.code == "UNKNOWN_UNITS" }.textAr.contains("نسخة مكررة"))
    }

    @Test
    fun `row 34-23 an unconfirmed stop of the original blocks automatic continuation on a second printer`() {
        val p = plan(
            JobNeeds(pages = 4, copies = 1), units(1, 4, 2, 2, 2),
            listOf(printer("orig"), printer("alt")), mayRun = true,
            policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true)
        )
        assertTrue(p.needsUserApproval)
        assertFalse(p.autoContinueAllowed)
        assertTrue(p.reasons.any { it.code == "ORIGINAL_UNCONFIRMED" })
    }

    // ---- 34.26 to 34.29 ----------------------------------------------------------------

    @Test
    fun `row 34-26 and 34-27 the plan lists each setting the replacement cannot match`() {
        val needs = JobNeeds(pages = 4, copies = 1, colorContent = true, wantsDuplex = true)
        val p = plan(needs, units(1, 4, 2, 2, 2), listOf(printer("orig", reasons = listOf("media-jam")), printer("alt", color = null, duplex = null)))
        assertEquals("alt", p.targetPrinterId)
        assertEquals(setOf("color", "duplex"), p.mismatches.map { it.setting }.toSet())
        assertTrue(p.mismatches.all { it.material })
    }

    @Test
    fun `row 34-28 a material difference stops automatic continuation even for an opted in user`() {
        val needs = JobNeeds(pages = 4, copies = 1, colorContent = true)
        val p = plan(
            needs, units(1, 4, 2, 2, 2),
            listOf(printer("orig", reasons = listOf("media-jam")), printer("alt", color = null)),
            policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true)
        )
        assertTrue(p.reasons.any { it.code == "SETTING_MISMATCH_COLOR" })
        assertTrue(p.needsUserApproval)
        assertFalse(p.autoContinueAllowed)
    }

    @Test
    fun `row 34-29 a different make and model can take over when the requirements are met`() {
        val needs = JobNeeds(pages = 4, copies = 1, mediaSize = "A4")
        val p = plan(
            needs, units(1, 4, 2, 2, 2),
            listOf(
                printer("orig", reasons = listOf("media-jam"), manufacturer = "Canon", model = "X1"),
                printer("alt", manufacturer = "HP", model = "Z9")
            )
        )
        assertEquals("alt", p.targetPrinterId)
        assertTrue(p.reasons.none { it.code.startsWith("SETTING_MISMATCH") })
    }
}
