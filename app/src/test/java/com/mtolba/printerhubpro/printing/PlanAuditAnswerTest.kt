package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 34.25: the audit stored with the user's answer contains the answer and the alternate printer.
 * Note: the task text called this a native Rust test, but Plan.audit is Kotlin (PrintRecoveryPlanner.kt) and the Rust
 * crate has no audit at all, so the proof is Kotlin.
 * Mutations: make auditWithAnswer return plan.audit and tests 1, 2 and 4 fail; make alternatePrinterIdOf return the
 * target without comparing and test 3 fails; make a repository path store plan.audit again and the source guard fails.
 */
class PlanAuditAnswerTest {
    private fun printer(id: String) = PrinterSnapshot(
        printerId = id, displayName = "Printer $id", protocol = "IPP", reachable = true, operationalState = "IDLE",
        stateReasons = emptyList(),
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"), supportedMediaTypes = listOf("stationery"),
        supportsColor = true, supportsDuplex = true, queuedJobs = 0, stateSource = "ipp", capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    // Submitted equals confirmed, so the original is not still running; it is not a candidate, so the plan has to
    // pick the alternate.
    private fun planOn(original: String, candidates: List<PrinterSnapshot>) = PrintRecoveryPlanner.planFromJournal(
        jobId = "k", needs = JobNeeds(pages = 4),
        progress = JobProgress(copies = 1, pagesPerCopy = 4, lastSubmittedUnit = 2, lastAcceptedUnit = 2, lastConfirmedUnit = 2),
        originalPrinterId = original, candidates = candidates, nowMs = 1_000L
    )

    @Test fun `the stored audit holds the user's answer and the alternate printer`() {
        val plan = planOn("p1", listOf(printer("p2")))
        assertEquals("fixture guard: the plan must target the alternate", "p2", plan.targetPrinterId)
        val audit = PrintRecoveryPlanner.auditWithAnswer(plan, approved = true)
        assertTrue(audit.containsAll(plan.audit))
        assertTrue(audit.contains("userAnswer=APPROVED question=recovery plan explicit=true"))
        assertTrue(audit.contains("answeredAlternatePrinter=p2"))
        assertTrue("plan.audit alone has no answer", plan.audit.none { it.startsWith("userAnswer=") })
    }

    @Test fun `a decline and the second confirmation are told apart`() {
        val plan = planOn("p1", listOf(printer("p2")))
        assertTrue(PrintRecoveryPlanner.auditWithAnswer(plan, false).contains("userAnswer=DECLINED question=recovery plan explicit=true"))
        assertTrue(PrintRecoveryPlanner.auditWithAnswer(plan, true, "resend unconfirmed pages")
            .contains("userAnswer=APPROVED question=resend unconfirmed pages explicit=true"))
    }

    @Test fun `the plan audit itself names the alternate, and says none when there is none`() {
        assertTrue(planOn("p1", listOf(printer("p2"))).audit.contains("alternatePrinter=p2"))
        assertEquals("none", PrintRecoveryPlanner.alternatePrinterIdOf("p1", "p1"))
        assertEquals("none", PrintRecoveryPlanner.alternatePrinterIdOf("p1", null))
        assertEquals("not recorded", PrintRecoveryPlanner.alternatePrinterIdOf("", "p2"))
    }

    @Test fun `the journal keeps the answer with its audit`() {
        val plan = planOn("p1", listOf(printer("p2")))
        val j = JobCheckpointJournal(InMemoryCheckpointStore())
        j.begin("k", "p1")
        assertTrue(j.recordApproval("k", ApprovalAnswer.APPROVED, "p2", PrintRecoveryPlanner.auditWithAnswer(plan, true)))
        val stored = j.approvalsOf("k").single()
        assertEquals("p2", stored.alternativePrinterId)
        assertTrue(stored.planAudit.any { it.startsWith("userAnswer=APPROVED") })
        assertTrue(stored.planAudit.contains("answeredAlternatePrinter=p2"))
    }

    @Test fun `both answer paths in the repository store the audit with the answer`() {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
            "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load PrinterRepository.kt from ${File(".").absolutePath}", f)
        val text = f!!.readText()
        assertEquals(2, Regex("""PrintRecoveryPlanner\.auditWithAnswer\(""").findAll(text).count())
        assertFalse("no recordApproval may store the bare plan.audit",
            Regex("""recordApproval\([^)]*plan\.audit""").containsMatchIn(text))
    }
}
