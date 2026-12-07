package com.mtolba.printerhubpro.printing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 36.4, driven with a real journal on an in-memory store (the fake): a recovery part starts only
 * on a named printer with the user's yes, carries only the planner's units, and lands in the
 * journal under the original's group with the next part index. Needs C batches 5, 6 (partsOf), 11, 12.
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class RecoveryPartStartTest {
    private fun journal() = JobCheckpointJournal(InMemoryCheckpointStore(), { 1_000L })

    private fun plan(
        jobId: String = "orig",
        target: String? = "p2",
        resend: List<PrintRecoveryPlanner.UnitKey> = listOf(
            PrintRecoveryPlanner.UnitKey(0, 3, 3), PrintRecoveryPlanner.UnitKey(0, 4, 4)
        )
    ) = PrintRecoveryPlanner.Plan(
        jobId = jobId, targetPrinterId = target, targetPrinterName = target, toResend = resend,
        confirmed = emptyList(), unknown = emptyList(), copiesCompleted = 0, copiesUntouched = emptyList(),
        duplicateRisk = false, needsUserApproval = true, autoContinueAllowed = false, orderPreserved = true,
        evidenceLevel = PrintRecoveryPlanner.EvidenceLevel.PAGE, evidenceStale = false,
        mismatches = emptyList(), reasons = emptyList(), audit = emptyList(), idempotencyKeys = emptyList()
    )

    private fun JobCheckpointJournal.seedOriginal(groupKey: String? = null, partIndex: Int? = null) = runBlocking {
        runJournaled(
            "orig", "p1", needs = RecordedJobNeeds(pages = 8, copies = 1, mediaSize = "iso_a4_210x297mm"),
            groupKey = groupKey, partIndex = partIndex
        ) { Result.success(Unit) }
    }

    private fun refusedCode(d: RecoveryPartStart.Decision) = (d as RecoveryPartStart.Decision.Refused).code
    private val yes = PrintRecoveryAudit.Approval.GRANTED

    @Test
    fun refusesWithoutATargetPrinter() {
        val j = journal().also { it.seedOriginal() }
        assertEquals("NO_TARGET_PRINTER", refusedCode(RecoveryPartStart.decide(j, "orig", plan(target = null), yes)))
        assertEquals("NO_TARGET_PRINTER", refusedCode(RecoveryPartStart.decide(j, "orig", plan(target = " "), yes)))
    }

    @Test
    fun refusesUnlessTheUserSaidYes() {
        val j = journal().also { it.seedOriginal() }
        assertEquals("NO_APPROVAL", refusedCode(RecoveryPartStart.decide(j, "orig", plan(), PrintRecoveryAudit.Approval.NOT_ASKED)))
        assertEquals("NO_APPROVAL", refusedCode(RecoveryPartStart.decide(j, "orig", plan(), PrintRecoveryAudit.Approval.DECLINED)))
    }

    @Test
    fun refusesWhenNothingIsKnownToHaveMissedThePaper() {
        val j = journal().also { it.seedOriginal() }
        assertEquals("NOTHING_TO_SEND", refusedCode(RecoveryPartStart.decide(j, "orig", plan(resend = emptyList()), yes)))
    }

    @Test
    fun refusesAnUnknownOriginalOrAPlanForAnotherJob() {
        val j = journal().also { it.seedOriginal() }
        assertEquals("UNKNOWN_ORIGINAL", refusedCode(RecoveryPartStart.decide(j, "gone", plan(jobId = "gone"), yes)))
        assertEquals("NO_ORIGINAL", refusedCode(RecoveryPartStart.decide(j, "", plan(), yes)))
        assertEquals("PLAN_FOR_ANOTHER_JOB", refusedCode(RecoveryPartStart.decide(j, "orig", plan(jobId = "other"), yes)))
    }

    @Test
    fun anUngroupedOriginalGivesItsOwnKeyAsTheGroupAndPartOne() {
        val j = journal().also { it.seedOriginal() }
        val go = RecoveryPartStart.decide(j, "orig", plan(), yes) as RecoveryPartStart.Decision.Go
        assertEquals("p2", go.printerId)
        assertEquals("orig", go.groupKey)
        assertEquals(1, go.partIndex)
        assertEquals(2, go.unitCount)
    }

    @Test
    fun aGroupedOriginalKeepsItsGroupAndTheNextPartIndexIsUsed() {
        val j = journal().also { it.seedOriginal(groupKey = "g", partIndex = 0) }
        runBlocking { j.runJournaled("part1", "p3", groupKey = "g", partIndex = 1) { Result.success(Unit) } }
        val go = RecoveryPartStart.decide(j, "orig", plan(), yes) as RecoveryPartStart.Decision.Go
        assertEquals("g", go.groupKey)
        assertEquals(2, go.partIndex)
    }

    @Test
    fun theNeedsCarryOnlyThePartsPageCountAndNothingIsInvented() {
        val j = journal().also { it.seedOriginal() }
        val go = RecoveryPartStart.decide(j, "orig", plan(), yes) as RecoveryPartStart.Decision.Go
        assertEquals(RecordedJobNeeds(pages = 8, copies = 1, mediaSize = "iso_a4_210x297mm", selectedPages = 2), go.needs)
        val bare = journal()
        runBlocking { bare.runJournaled("orig", "p1") { Result.success(Unit) } }
        assertNull((RecoveryPartStart.decide(bare, "orig", plan(), yes) as RecoveryPartStart.Decision.Go).needs)
    }

    @Test
    fun theStartedPartLandsInTheJournalUnderTheGroupWithItsNeeds() {
        val j = journal().also { it.seedOriginal(groupKey = "g", partIndex = 0) }
        val go = RecoveryPartStart.decide(j, "orig", plan(), yes) as RecoveryPartStart.Decision.Go
        runBlocking {
            j.runJournaled("part-key", go.printerId, needs = go.needs, groupKey = go.groupKey, partIndex = go.partIndex) {
                Result.success(Unit)
            }
        }
        val parts = j.partsOf("g")
        assertEquals(listOf("orig", "part-key"), parts.map { it.idempotencyKey })
        assertEquals(listOf(0, 1), parts.map { it.partIndex })
        assertEquals("p2", parts.last().printerId)
        assertEquals(2, parts.last().needs?.selectedPages)
        assertTrue(parts.first().needs?.selectedPages == null)
    }

    @Test
    fun theOriginalJoinsTheGroupAtIndexZeroBeforeThePartIsWritten() {
        val j = journal().also { it.seedOriginal() }
        val go = RecoveryPartStart.decide(j, "orig", plan(), yes) as RecoveryPartStart.Decision.Go
        assertEquals(0, go.originalPartIndex)
        assertTrue(RecoveryPartStart.claimGroup(j, "orig", go))
        assertEquals("orig", j.get("orig")!!.groupKey)
        assertEquals(0, j.get("orig")!!.partIndex)
        assertEquals(listOf("orig"), j.partsOf("orig").map { it.idempotencyKey })
        // idempotent
        assertTrue(RecoveryPartStart.claimGroup(j, "orig", go))
    }

    @Test
    fun aGroupedOriginalIsClaimedAtItsOwnIndex() {
        val j = journal().also { it.seedOriginal(groupKey = "g", partIndex = 2) }
        val go = RecoveryPartStart.decide(j, "orig", plan(), yes) as RecoveryPartStart.Decision.Go
        assertEquals(2, go.originalPartIndex)
        assertEquals(3, go.partIndex)
        assertTrue(RecoveryPartStart.claimGroup(j, "orig", go))
    }

    @Test
    fun whenTheJournalRefusesTheGroupNothingIsChangedAndClaimIsFalse() {
        val j = journal().also { it.seedOriginal() }
        // another checkpoint already holds index 0 of the group the original would get
        runBlocking { j.runJournaled("squatter", "p9", groupKey = "orig", partIndex = 0) { Result.success(Unit) } }
        val go = RecoveryPartStart.decide(j, "orig", plan(), yes) as RecoveryPartStart.Decision.Go
        assertEquals(false, RecoveryPartStart.claimGroup(j, "orig", go))
        assertNull(j.get("orig")!!.groupKey)
        assertNull(j.get("orig")!!.partIndex)
        assertEquals(listOf("squatter"), j.partsOf("orig").map { it.idempotencyKey })
    }
}
