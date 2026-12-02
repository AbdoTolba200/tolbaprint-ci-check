package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 29.6 and 30.4: the user's policy - preferred printer, stated priority, approval limit - moves
 * the decision, and the score is presented as an ordering rather than a promise.
 */
class PrintPolicyTest {

    private fun printer(
        id: String,
        isDefault: Boolean = false,
        queued: Int? = 0,
        trayFill: Int = 60,
        state: String = "IDLE"
    ) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = state,
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", trayFill)),
        supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"),
        supportedMediaTypes = listOf("stationery"),
        supportsColor = true,
        supportsDuplex = true,
        queuedJobs = queued,
        isDefault = isDefault,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = 5
    )

    @Test
    fun `the printer the user prefers wins over the system default`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaSize = "A4"),
            listOf(printer("default", isDefault = true), printer("mine", trayFill = 20)),
            DecisionPolicy(preferredPrinterId = "mine")
        )
        assertEquals("mine", decision.chosenPrinterId)
        assertTrue(decision.eligible.first { it.printerId == "mine" }.reasons.any { it.code == "PREFERRED" })
    }

    @Test
    fun `a preference never gets a printer past a hard constraint`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, colorContent = true, mediaSize = "A4"),
            listOf(printer("mine").copy(supportsColor = false), printer("other")),
            DecisionPolicy(preferredPrinterId = "mine")
        )
        assertEquals("other", decision.chosenPrinterId)
        assertTrue(decision.rejected.any { it.printerId == "mine" })
    }

    @Test
    fun `each stated priority moves the weights that exist and nothing else`() {
        assertEquals(DecisionWeights.DEFAULT, DecisionWeights.forPriority(PrintPriority.BALANCED))
        assertTrue(DecisionWeights.forPriority(PrintPriority.SPEED).queue > DecisionWeights.DEFAULT.queue)
        assertTrue(DecisionWeights.forPriority(PrintPriority.COST).resources > DecisionWeights.DEFAULT.resources)
        assertTrue(DecisionWeights.forPriority(PrintPriority.QUALITY).capability > DecisionWeights.DEFAULT.capability)
        // Nothing else moves: a priority is not a licence to change five weights at once.
        assertEquals(DecisionWeights.DEFAULT.resources, DecisionWeights.forPriority(PrintPriority.SPEED).resources, 0.0001)
        assertEquals(DecisionWeights.DEFAULT.queue, DecisionWeights.forPriority(PrintPriority.COST).queue, 0.0001)
    }

    @Test
    fun `a slower queue costs more when the user asked for speed`() {
        val needs = JobNeeds(pages = 2, mediaSize = "A4")
        val printers = listOf(printer("queued", queued = 3, trayFill = 60), printer("free", trayFill = 40))
        val balanced = PrintDecisionEngine.decide(needs, printers, DecisionPolicy())
        val speedy = PrintDecisionEngine.decide(
            needs,
            printers,
            DecisionPolicy(weights = DecisionWeights.forPriority(PrintPriority.SPEED))
        )
        val gapBalanced = balanced.eligible.first { it.printerId == "free" }.score -
            balanced.eligible.first { it.printerId == "queued" }.score
        val gapSpeedy = speedy.eligible.first { it.printerId == "free" }.score -
            speedy.eligible.first { it.printerId == "queued" }.score
        assertTrue(gapSpeedy > gapBalanced)
    }

    @Test
    fun `the approval limit needs the user above it and stays quiet below it`() {
        val needs = JobNeeds(pages = 40, selectedPages = 20, mediaSize = "A4")
        val over = PrintDecisionEngine.decide(
            needs,
            listOf(printer("solo")),
            DecisionPolicy(approvalPageLimit = 10)
        )
        assertTrue(over.needsUserConfirmation)
        assertTrue(over.warnings.any { it.code == "APPROVAL_LIMIT" })

        val under = PrintDecisionEngine.decide(
            JobNeeds(pages = 4, mediaSize = "A4"),
            listOf(printer("solo")),
            DecisionPolicy(approvalPageLimit = 10)
        )
        assertFalse(under.needsUserConfirmation)
        assertFalse(under.warnings.any { it.code == "APPROVAL_LIMIT" })
    }

    @Test
    fun `an unknown page count is not measured against the approval limit`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = null, mediaSize = "A4"),
            listOf(printer("solo")),
            DecisionPolicy(approvalPageLimit = 10)
        )
        assertFalse(decision.warnings.any { it.code == "APPROVAL_LIMIT" })
        assertNull(JobNeeds(pages = null).effectivePages)
    }

    @Test
    fun `the score is described as an ordering, not a promise`() {
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 2, mediaSize = "A4"), listOf(printer("solo")))
        assertTrue(decision.explanation.any { it.contains("ليست ضمانًا للوقت أو الجودة") })
    }

    @Test
    fun `weights are data, so calibration changes the outcome`() {
        val needs = JobNeeds(pages = 2, mediaSize = "A4")
        val printers = listOf(printer("queued", queued = 4), printer("free", trayFill = 10))
        val default = PrintDecisionEngine.decide(needs, printers, DecisionPolicy())
        val calibrated = PrintDecisionEngine.decide(
            needs,
            printers,
            DecisionPolicy(weights = DecisionWeights(queue = 8.0))
        )
        val queuedDefault = default.eligible.first { it.printerId == "queued" }.score
        val queuedCalibrated = calibrated.eligible.first { it.printerId == "queued" }.score
        assertTrue(queuedCalibrated < queuedDefault)
    }
}
