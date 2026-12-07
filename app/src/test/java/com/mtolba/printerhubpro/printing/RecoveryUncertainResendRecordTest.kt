package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 50.45: the record of an explicit resend of unconfirmed pages names the count and says the approval was explicit.
 *
 * Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class RecoveryUncertainResendRecordTest {

    private fun plan() = PrintRecoveryPlanner.Plan(
        jobId = "job1",
        targetPrinterId = "prn-1",
        targetPrinterName = "Printer One",
        toResend = emptyList(),
        confirmed = emptyList(),
        unknown = emptyList(),
        copiesCompleted = 1,
        copiesUntouched = emptyList(),
        duplicateRisk = true,
        needsUserApproval = true,
        autoContinueAllowed = false,
        orderPreserved = true,
        evidenceLevel = PrintRecoveryPlanner.EvidenceLevel.JOB,
        evidenceStale = false,
        mismatches = emptyList(),
        reasons = emptyList(),
        audit = emptyList(),
        idempotencyKeys = emptyList(),
        originalPrinterId = "prn-1"
    )

    @Test
    fun theLineNamesTheCountAndThatTheApprovalWasExplicit() {
        val line = RecoveryDecisionRecord.uncertainResendApproved(plan(), units = 2)
        assertEquals("APPROVED_UNCERTAIN_RESEND", line.data.getValue("decision"))
        assertEquals("2", line.data.getValue("units"))
        assertEquals("true", line.data.getValue("explicit"))
        assertEquals("user (second confirmation)", line.data.getValue("source"))
        assertTrue(line.message.isNotEmpty())
    }
}
