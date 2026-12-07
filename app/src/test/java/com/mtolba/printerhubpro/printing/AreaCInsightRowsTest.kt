package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Area C, rows 29.3, 35.4, 35.5, 35.6. Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class AreaCInsightRowsTest {

    private fun printer(id: String, manufacturer: String? = null, model: String? = null, firmware: String? = null, accessories: List<String>? = null, reasons: List<String> = emptyList()) =
        PrinterSnapshot(
            printerId = id, displayName = "Printer $id", protocol = "IPP", reachable = true,
            operationalState = "IDLE", stateReasons = reasons,
            trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60, true)),
            supportedMediaSizes = listOf("iso_a4_210x297mm"), supportedMediaTypes = listOf("stationery"),
            supportsColor = true, supportsDuplex = true, queuedJobs = 0,
            stateSource = "ipp", capabilitySource = "ipp", snapshotAgeSeconds = 5,
            manufacturer = manufacturer, model = model, firmware = firmware, accessories = accessories
        )

    private fun outcomes(n: Int, byUser: Boolean = false, ok: Boolean = true, code: String? = null) =
        (1..n).map { PrintUsageLearning.Outcome("j$it", "p", chosenByUser = byUser, succeeded = ok, failureCode = code) }

    @Test
    fun `row 29-3 the decision record carries the identity that was reported and says unknown for the rest`() {
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, mediaSize = "iso_a4_210x297mm"),
            listOf(printer("a", manufacturer = "HP", model = "M404", firmware = "2.1", accessories = listOf("duplexer")))
        )
        val line = d.snapshotFacts.single { it.startsWith("identity ") }
        assertTrue(line.contains("manufacturer=HP"))
        assertTrue(line.contains("model=M404"))
        assertTrue(line.contains("firmware=2.1"))
        assertTrue(line.contains("accessories=duplexer"))
        val partial = PrintDecisionEngine.decide(JobNeeds(pages = 1, mediaSize = "iso_a4_210x297mm"), listOf(printer("b", manufacturer = "HP")))
        assertTrue(partial.snapshotFacts.single { it.startsWith("identity ") }.contains("model=unknown"))
        val none = PrintDecisionEngine.decide(JobNeeds(pages = 1, mediaSize = "iso_a4_210x297mm"), listOf(printer("c")))
        assertTrue(none.snapshotFacts.none { it.startsWith("identity ") })
    }

    @Test
    fun `row 35-4 repeated failures and a repeating error are counted and a small sample is not reported`() {
        val failing = outcomes(5, ok = false, code = "E42")
        val kinds = PrintUsageLearning.anomalies(failing).map { it.kind }
        assertTrue("REPEATED_FAILURE" in kinds)
        assertTrue("REPEATED_ERROR_E42" in kinds)
        assertTrue(PrintUsageLearning.anomalies(outcomes(3, ok = false, code = "E42")).isEmpty())
    }

    @Test
    fun `row 35-5 learning uses the user's explicit choices, can be reviewed and can be turned off`() {
        val base = DecisionWeights()
        val learned = PrintUsageLearning.adjust(base, outcomes(8, byUser = true))
        assertTrue(learned.weights.preference > base.preference)
        assertEquals(8, learned.samples)
        assertTrue(PrintUsageLearning.describe(learned).contains("8"))
        val off = PrintUsageLearning.adjust(base, outcomes(8, byUser = true), enabled = false)
        assertEquals(base, off.weights)
        assertTrue(off.notes.single().contains("متوقف"))
        assertEquals(base, PrintUsageLearning.adjust(base, outcomes(2, byUser = true)).weights)
    }

    @Test
    fun `row 35-5 a learned preference never removes the confirmation or passes a hard constraint`() {
        val learned = PrintUsageLearning.adjust(DecisionWeights(), outcomes(8, byUser = true)).weights
        val policy = DecisionPolicy(weights = learned, preferredPrinterId = "jam")
        val d = PrintDecisionEngine.decide(JobNeeds(pages = 1, mediaSize = "iso_a4_210x297mm"), listOf(printer("jam", reasons = listOf("media-jam"))), policy)
        assertNull(d.chosenPrinterId)
        val tie = PrintDecisionEngine.decide(JobNeeds(pages = 1, mediaSize = "iso_a4_210x297mm"), listOf(printer("a"), printer("b")), policy)
        assertTrue(tie.needsUserConfirmation)
    }

    @Test
    fun `row 35-6 a choice from outside the rules cannot pass a hard constraint`() {
        val needs = JobNeeds(pages = 1, mediaSize = "iso_a4_210x297mm")
        val plan = PrintOrchestrator.plan(
            needs, listOf(printer("ok"), printer("jam", reasons = listOf("media-jam"))),
            userChosenPrinterId = "jam"
        )
        assertTrue(plan.warnings.any { it.code == "USER_CHOICE_INVALID" })
        assertFalse(plan.selection == PrintOrchestrator.Selection.USER_CHOICE)
        assertEquals(PrintOrchestrator.Selection.NEEDS_USER, plan.selection)
    }
}
