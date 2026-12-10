package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §34: recovery after a job stops. Each test is one of the rules the spec states in words, so a
 * future change that breaks one of them fails here instead of on the user's paper.
 */
class PrintRecoveryPlannerTest {

    private fun printer(
        id: String,
        reasons: List<String> = emptyList(),
        color: Boolean? = true,
        duplex: Boolean? = true,
        sizes: List<String>? = listOf("iso_a4_210x297mm", "na_letter_8.5x11in"),
        flipEdges: List<String>? = null,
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
        supportedMediaSizes = sizes,
        supportedMediaTypes = listOf("stationery"),
        supportsColor = color,
        supportsDuplex = duplex,
        supportedFlipEdges = flipEdges,
        supportsCollate = collate,
        supportedFinishings = finishings,
        queuedJobs = 0,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    private fun unit(
        copy: Int,
        page: Int,
        seq: Int,
        state: PrintRecoveryPlanner.UnitState,
        evidence: String = "ipp-job-state",
        updatedAtMs: Long = 0L
    ) = PrintRecoveryPlanner.UnitProgress(
        key = PrintRecoveryPlanner.UnitKey(copy, page, seq),
        state = state,
        evidence = evidence,
        updatedAtMs = updatedAtMs
    )

    @Test
    fun `confirmed units are never resent`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 2, 2, PrintRecoveryPlanner.UnitState.NOT_STARTED),
            unit(0, 3, 3, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-1",
            needs = JobNeeds(pages = 4, mediaSize = "A4"),
            // Explicit source ownership, without weakening the existing approval assertion.
            progress = progress.map { it.copy(originJobId = "job-1") },
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1")),
            policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true)
        )
        assertEquals(2, plan.confirmed.size)
        assertEquals(listOf(2, 3), plan.toResend.map { it.sequenceIndex })
        assertFalse(plan.duplicateRisk)
        assertFalse(plan.needsUserApproval)
        assertEquals("p1", plan.targetPrinterId)
    }

    @Test
    fun `submitted but unconfirmed is unknown and is never auto resent`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.SUBMITTED),
            unit(0, 2, 2, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-2",
            needs = JobNeeds(pages = 3),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(listOf(1), plan.unknown.map { it.sequenceIndex })
        assertEquals(listOf(2), plan.toResend.map { it.sequenceIndex })
        assertTrue(plan.duplicateRisk)
        assertTrue(plan.needsUserApproval)
        assertTrue(plan.reasons.any { it.code == "UNKNOWN_UNITS" })
    }

    @Test
    fun `a unit the printer reported as failed is safe to resend`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.FAILED),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-3",
            needs = JobNeeds(pages = 2),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(listOf(0, 1), plan.toResend.map { it.sequenceIndex })
        assertTrue(plan.unknown.isEmpty())
        assertFalse(plan.duplicateRisk)
    }

    @Test
    fun `a job that stopped in the fourth copy knows which copies finished`() {
        val progress = mutableListOf<PrintRecoveryPlanner.UnitProgress>()
        var seq = 0
        for (copy in 0 until 5) {
            for (page in 0 until 20) {
                val state = when {
                    copy < 3 -> PrintRecoveryPlanner.UnitState.CONFIRMED
                    copy == 3 && page < 5 -> PrintRecoveryPlanner.UnitState.CONFIRMED
                    else -> PrintRecoveryPlanner.UnitState.NOT_STARTED
                }
                progress += unit(copy, page, seq, state)
                seq++
            }
        }
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-4",
            needs = JobNeeds(pages = 20, copies = 5),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(3, plan.copiesCompleted)
        assertEquals(listOf(4), plan.copiesUntouched)
        // Copy 3 has 5 confirmed pages, so 15 pages of it plus all of copy 4 remain.
        assertEquals(15 + 20, plan.toResend.size)
        assertEquals(65, plan.confirmed.size)
    }

    @Test
    fun `an original job that may still be running blocks everything automatic`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.ACCEPTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-5",
            needs = JobNeeds(pages = 1),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = true,
            candidates = listOf(printer("p1")),
            policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true)
        )
        assertTrue(plan.needsUserApproval)
        assertFalse(plan.autoContinueAllowed)
        assertTrue(plan.reasons.any { it.code == "ORIGINAL_UNCONFIRMED" })
        assertEquals(listOf(0), plan.unknown.map { it.sequenceIndex })
    }

    @Test
    fun `automatic continuation needs the policy and a clean plan`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-6",
            needs = JobNeeds(pages = 2, mediaSize = "A4"),
            // Bind the synthetic record to its actual job; unbound evidence must never authorize recovery.
            progress = progress.map { it.copy(originJobId = "job-6") },
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1")),
            policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true)
        )
        assertFalse(plan.needsUserApproval)
        assertTrue(plan.autoContinueAllowed)
    }

    @Test
    fun `without the policy a clean plan still asks the user`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-7",
            needs = JobNeeds(pages = 2),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertTrue(plan.needsUserApproval)
        assertFalse(plan.autoContinueAllowed)
    }

    @Test
    fun `a jammed original is replaced by a compatible alternative`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.NOT_STARTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-8",
            needs = JobNeeds(pages = 1, mediaSize = "A4"),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1", reasons = listOf("media-jam")), printer("p2"))
        )
        assertEquals("p2", plan.targetPrinterId)
        assertTrue(plan.reasons.any { it.code == "ALTERNATIVE_CHOSEN" })
        assertTrue(plan.reasons.any { it.code == "ORIGINAL_UNAVAILABLE" })
    }

    @Test
    fun `a replacement that cannot take the paper is rejected and named`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.NOT_STARTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-9",
            needs = JobNeeds(pages = 1, mediaSize = "A4"),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(
                printer("p1", reasons = listOf("media-jam")),
                printer("p2", sizes = listOf("iso_a3_297x420mm"))
            )
        )
        assertNull(plan.targetPrinterId)
        assertTrue(plan.reasons.any { it.code == "ALTERNATIVE_REJECTED_p2" })
        assertTrue(plan.reasons.any { it.code == "NO_ALTERNATIVE" })
        assertTrue(plan.needsUserApproval)
    }

    @Test
    fun `an unconfirmed colour capability on the replacement needs the user`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.NOT_STARTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-10",
            needs = JobNeeds(pages = 1, colorContent = true),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1", reasons = listOf("media-jam")), printer("p2", color = null))
        )
        assertEquals("p2", plan.targetPrinterId)
        val mismatch = plan.mismatches.single()
        assertEquals("color", mismatch.setting)
        assertTrue(mismatch.material)
        assertTrue(plan.needsUserApproval)
        assertTrue(plan.reasons.any { it.code == "SETTING_MISMATCH_COLOR" })
    }

    @Test
    fun `duplex the replacement cannot confirm needs the user`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.NOT_STARTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-11",
            needs = JobNeeds(pages = 2, wantsDuplex = true),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1", reasons = listOf("media-jam")), printer("p2", duplex = null))
        )
        assertEquals("duplex", plan.mismatches.single().setting)
        assertTrue(plan.needsUserApproval)
    }

    @Test
    fun `a copy split across printers needs the user`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 2, 2, PrintRecoveryPlanner.UnitState.NOT_STARTED),
            unit(0, 3, 3, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-12",
            needs = JobNeeds(pages = 4, mediaSize = "A4"),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1", reasons = listOf("media-jam")), printer("p2"))
        )
        assertEquals("p2", plan.targetPrinterId)
        assertTrue(plan.needsUserApproval)
        assertTrue(plan.reasons.any { it.code == "COPY_SPLIT" })
    }

    @Test
    fun `the split policy permits it when the user allowed it`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 2, 2, PrintRecoveryPlanner.UnitState.NOT_STARTED),
            unit(0, 3, 3, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-13",
            needs = JobNeeds(pages = 4, mediaSize = "A4"),
            // Bind the synthetic record to its actual job; unbound evidence must never authorize recovery.
            progress = progress.map { it.copy(originJobId = "job-13") },
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1", reasons = listOf("media-jam")), printer("p2")),
            policy = PrintRecoveryPlanner.Policy(allowAutoContinue = true, allowSplitAcrossPrinters = true)
        )
        assertFalse(plan.needsUserApproval)
        assertTrue(plan.autoContinueAllowed)
    }

    @Test
    fun `a restarted job never resends what was in flight`() {
        // What the journal leaves after a restart: the unit that was in flight is unknown, not a fact.
        val stored = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.UNKNOWN),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-14",
            needs = JobNeeds(pages = 2),
            progress = stored,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(listOf(1), plan.toResend.map { it.sequenceIndex })
        assertEquals(listOf(0), plan.unknown.map { it.sequenceIndex })
        assertTrue(plan.duplicateRisk)
    }

    @Test
    fun `the newest record for a unit wins`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.SUBMITTED, updatedAtMs = 1000L),
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED, updatedAtMs = 2000L)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-15",
            needs = JobNeeds(pages = 1),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1")),
            nowMs = 3000L
        )
        assertEquals(1, plan.confirmed.size)
        assertTrue(plan.unknown.isEmpty())
    }

    @Test
    fun `idempotency keys name the unit and stay stable across retries`() {
        val progress = listOf(
            unit(1, 3, 0, PrintRecoveryPlanner.UnitState.NOT_STARTED),
            unit(1, 4, 1, PrintRecoveryPlanner.UnitState.SUBMITTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-16",
            needs = JobNeeds(pages = 4, copies = 2),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(listOf("job-16:1:3:1", "job-16:1:4:1"), plan.idempotencyKeys)
        assertEquals(2, plan.idempotencyKeys.distinct().size)
    }

    @Test
    fun `job level evidence is reported when there is no page evidence`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.ACCEPTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-17",
            needs = JobNeeds(pages = 1),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(PrintRecoveryPlanner.EvidenceLevel.JOB, plan.evidenceLevel)
        assertTrue(plan.reasons.any { it.code == "NO_PAGE_LEVEL_EVIDENCE" })
    }

    @Test
    fun `page evidence is reported when a unit is confirmed`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-18",
            needs = JobNeeds(pages = 1),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(PrintRecoveryPlanner.EvidenceLevel.PAGE, plan.evidenceLevel)
    }

    @Test
    fun `stale evidence asks for the user`() {
        val now = 10_000_000L
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED, updatedAtMs = now - 20 * 60 * 1000L),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-19",
            needs = JobNeeds(pages = 2),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1")),
            nowMs = now
        )
        assertTrue(plan.evidenceStale)
        assertTrue(plan.needsUserApproval)
        assertTrue(plan.reasons.any { it.code == "EVIDENCE_STALE" })
    }

    @Test
    fun `a hole in the sequence means the order is not preserved`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 3, 3, PrintRecoveryPlanner.UnitState.NOT_STARTED),
            unit(0, 5, 5, PrintRecoveryPlanner.UnitState.NOT_STARTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-20",
            needs = JobNeeds(pages = 6),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertFalse(plan.orderPreserved)
    }

    @Test
    fun `duplex doubles the units in a copy`() {
        val progress = mutableListOf<PrintRecoveryPlanner.UnitProgress>()
        var seq = 0
        for (page in 0 until 2) {
            for (side in 1..2) {
                progress += PrintRecoveryPlanner.UnitProgress(
                    key = PrintRecoveryPlanner.UnitKey(0, page, seq, side),
                    state = PrintRecoveryPlanner.UnitState.CONFIRMED,
                    evidence = "ipp"
                )
                seq++
            }
        }
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-21",
            needs = JobNeeds(pages = 2, copies = 1, wantsDuplex = true),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(1, plan.copiesCompleted)
        assertEquals(4, plan.confirmed.size)
    }

    @Test
    fun `the audit records what the plan was built on`() {
        val progress = listOf(
            unit(0, 0, 0, PrintRecoveryPlanner.UnitState.CONFIRMED),
            unit(0, 1, 1, PrintRecoveryPlanner.UnitState.SUBMITTED)
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-22",            needs = JobNeeds(pages = 2),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertTrue(plan.audit.any { it.contains("job=job-22") })
        assertTrue(plan.audit.any { it.contains("confirmed=1 unknown=1") })
        assertTrue(plan.audit.any { it.contains("approval=true") })
    }

    @Test
    fun `journal watermarks become confirmed unknown and untouched units`() {
        val units = PrintRecoveryPlanner.fromJournalUnits(
            copies = 2,
            pagesPerCopy = 4,
            lastSubmittedUnit = 6,
            lastAcceptedUnit = 6,
            lastConfirmedUnit = 4
        )
        assertEquals(8, units.size)
        assertEquals(4, units.count { it.state == PrintRecoveryPlanner.UnitState.CONFIRMED })
        assertEquals(2, units.count { it.state == PrintRecoveryPlanner.UnitState.UNKNOWN })
        assertEquals(2, units.count { it.state == PrintRecoveryPlanner.UnitState.NOT_STARTED })
    }

    @Test
    fun `journal units keep the copy and page they belong to`() {
        val units = PrintRecoveryPlanner.fromJournalUnits(
            copies = 2,
            pagesPerCopy = 4,
            lastSubmittedUnit = 0,
            lastAcceptedUnit = 0,
            lastConfirmedUnit = 0
        )
        val fifth = units[4]
        assertEquals(1, fifth.key.copyIndex)
        assertEquals(0, fifth.key.pageIndex)
        assertEquals(4, fifth.key.sequenceIndex)
    }

    @Test
    fun `an unknown journal plan claims nothing`() {
        val units = PrintRecoveryPlanner.fromJournalUnits(
            copies = 0,
            pagesPerCopy = 0,
            lastSubmittedUnit = 0,
            lastAcceptedUnit = 0,
            lastConfirmedUnit = 0
        )
        assertEquals(1, units.size)
        assertEquals(PrintRecoveryPlanner.UnitState.UNKNOWN, units.single().state)
        assertTrue(units.single().evidence.contains("plan-unknown"))
    }

    @Test
    fun `a journal resume never resends confirmed pages and asks about the rest`() {
        val units = PrintRecoveryPlanner.fromJournalUnits(
            copies = 1,
            pagesPerCopy = 6,
            lastSubmittedUnit = 5,
            lastAcceptedUnit = 4,
            lastConfirmedUnit = 2
        )
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-23",
            needs = JobNeeds(pages = 6),
            progress = units,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1"))
        )
        assertEquals(2, plan.confirmed.size)
        assertEquals(3, plan.unknown.size)
        assertEquals(listOf(5), plan.toResend.map { it.sequenceIndex })
        assertTrue(plan.duplicateRisk)
        assertTrue(plan.needsUserApproval)
    }

    @Test
    fun `an unconfirmed flip edge on the replacement needs the user`() {
        // The same rule as colour and duplex: a capability the replacement did not report is unknown,
        // not a mismatch, and for a recovery unknown is not good enough - the person decides.
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.NOT_STARTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-20",
            needs = JobNeeds(pages = 2, wantsDuplex = true, flipEdge = "short"),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1", reasons = listOf("media-jam")), printer("p2", flipEdges = null))
        )
        assertEquals("p2", plan.targetPrinterId)
        val mismatch = plan.mismatches.single()
        assertEquals("flip", mismatch.setting)
        assertTrue(mismatch.material)
        assertTrue(plan.needsUserApproval)
        assertTrue(plan.reasons.any { it.code == "SETTING_MISMATCH_FLIP" })
    }

    @Test
    fun `unconfirmed collation on the replacement needs the user`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.NOT_STARTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-21",
            needs = JobNeeds(pages = 2, collate = true),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1", reasons = listOf("media-jam")), printer("p2", collate = null))
        )
        assertEquals("p2", plan.targetPrinterId)
        val mismatch = plan.mismatches.single()
        assertEquals("collate", mismatch.setting)
        assertTrue(mismatch.material)
        assertTrue(plan.needsUserApproval)
        assertTrue(plan.reasons.any { it.code == "SETTING_MISMATCH_COLLATE" })
    }

    @Test
    fun `unconfirmed finishing on the replacement needs the user`() {
        val progress = listOf(unit(0, 0, 0, PrintRecoveryPlanner.UnitState.NOT_STARTED))
        val plan = PrintRecoveryPlanner.plan(
            jobId = "job-22",
            needs = JobNeeds(pages = 1, finishing = "staple"),
            progress = progress,
            originalPrinterId = "p1",
            originalMayStillBeRunning = false,
            candidates = listOf(printer("p1", reasons = listOf("media-jam")), printer("p2", finishings = null))
        )
        assertEquals("p2", plan.targetPrinterId)
        val mismatch = plan.mismatches.single()
        assertEquals("finishing", mismatch.setting)
        assertTrue(mismatch.material)
        assertTrue(plan.needsUserApproval)
        assertTrue(plan.reasons.any { it.code == "SETTING_MISMATCH_FINISHING" })
    }

}
