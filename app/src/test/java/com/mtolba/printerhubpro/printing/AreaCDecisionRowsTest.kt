package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Area C, decision rows 29.x, 30.x, 35.1 to 35.3. Written against the real signatures and not
 * compiled or run by the author. Each test names the row it asserts.
 */
class AreaCDecisionRowsTest {

    private fun printer(
        id: String,
        state: String = "IDLE",
        reasons: List<String> = emptyList(),
        queued: Int? = 0,
        reachable: Boolean? = true,
        color: Boolean? = true,
        duplex: Boolean? = true,
        sizes: List<String>? = listOf("iso_a4_210x297mm"),
        types: List<String>? = listOf("stationery"),
        trays: List<ReportedTray> = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60)),
        bins: List<ReportedBin> = emptyList(),
        supplies: List<ReportedSupply> = listOf(ReportedSupply("K", SupplyKind.TONER, 60)),
        protocol: String = "IPP",
        age: Long = 5,
        remainingMs: Long? = null,
        dpi: List<Int>? = null,
        finishings: List<String>? = null,
        isDefault: Boolean = false
    ) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = protocol,
        reachable = reachable,
        operationalState = state,
        stateReasons = reasons,
        trays = trays,
        outputBins = bins,
        supplies = supplies,
        supportedMediaSizes = sizes,
        supportedMediaTypes = types,
        supportsColor = color,
        supportsDuplex = duplex,
        queuedJobs = queued,
        isDefault = isDefault,
        stateSource = "ipp",
        capabilitySource = "ipp",
        snapshotAgeSeconds = age,
        expectedRemainingMs = remainingMs,
        supportedResolutionsDpi = dpi,
        supportedFinishings = finishings
    )

    private val a4 = JobNeeds(pages = 10, copies = 2, mediaSize = "A4")

    // ---- 29.1 / 29.8 / 29.11 ----------------------------------------------------------

    @Test
    fun `row 29-1 the plan joins needs, printer state, resources and queue and never claims CONFIRMED`() {
        val plan = PrintOrchestrator.plan(a4, listOf(printer("a", queued = 0), printer("b", queued = 10)))
        assertEquals("a", plan.decision.chosenPrinterId)
        assertEquals(PrintOrchestrator.Selection.AUTO_CLEAR_WINNER, plan.selection)
        assertNotNull(plan.resources)
        assertTrue(plan.record.any { it.startsWith("plan: needs(pages=10, copies=2") })
        assertTrue(plan.record.any { it == "queue=0" })
        assertEquals(FactConfidence.REPORTED, plan.decision.confidence)
    }

    @Test
    fun `row 29-1 a capability the printer never reported is warned about and not assumed`() {
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, mediaSize = "A4", colorContent = true),
            listOf(printer("a", color = null))
        )
        assertEquals("a", d.chosenPrinterId)
        assertTrue(d.warnings.any { it.code == "COLOR_UNCONFIRMED" })
        assertTrue(d.needsUserConfirmation)
    }

    @Test
    fun `row 29-8 the plan names printer, tray, duplex, colour, copies, pages and resources`() {
        val plan = PrintOrchestrator.plan(
            JobNeeds(pages = 10, copies = 3, mediaSize = "A4", wantsDuplex = true, colorContent = false),
            listOf(printer("a"))
        )
        assertEquals("a", plan.decision.chosenPrinterId)
        assertEquals("t1", plan.decision.tray.trayId)
        assertTrue(plan.decision.duplex)
        assertFalse(plan.decision.color)
        assertNotNull(plan.resources)
        val line = plan.record.first { it.startsWith("plan:") }
        assertTrue(line.contains("pages=10"))
        assertTrue(line.contains("copies=3"))
        assertTrue(line.contains("duplex=true"))
        assertTrue(line.contains("size=A4"))
    }

    @Test
    fun `row 29-11 the record keeps the plan, the state facts, the tray and the ranking it was built on`() {
        val plan = PrintOrchestrator.plan(a4, listOf(printer("a", queued = 1, remainingMs = 120_000L), printer("b", queued = 10)))
        assertTrue(plan.record.any { it == "printer=a name=Printer a" })
        assertTrue(plan.record.any { it.startsWith("state=IDLE") && it.contains("source=ipp") })
        assertTrue(plan.record.any { it == "queue=1" })
        assertTrue(plan.record.any { it == "queueEstimateMs=120000" })
        assertTrue(plan.record.any { it == "chosenTray=t1" })
        assertTrue(plan.record.any { it.startsWith("selection=") && it.contains("chosen=a") && it.contains("ranked=a:") })
        assertTrue(plan.record.any { it == "alternatives=b" })
        assertTrue(plan.record.any { it == "confidence=REPORTED" })
    }

    // ---- 29.4 / 29.5 ------------------------------------------------------------------

    @Test
    fun `row 29-4 live state: unreachable, jam, full bins and queue each show up as stated`() {
        val d = PrintDecisionEngine.decide(
            a4,
            listOf(
                printer("off", reachable = false),
                printer("jam", reasons = listOf("media-jam")),
                printer("full", bins = listOf(ReportedBin("top", "FULL"))),
                printer("ok", queued = 3, state = "PROCESSING")
            )
        )
        assertEquals("ok", d.chosenPrinterId)
        fun blockers(id: String) = d.rejected.single { it.printerId == id }.blockers.map { it.code }
        assertTrue("PRINTER_OFFLINE" in blockers("off"))
        assertTrue(blockers("jam").any { it.startsWith("STATE_") })
        assertTrue("OUTPUT_BIN_FULL" in blockers("full"))
        val ok = d.eligible.single { it.printerId == "ok" }
        assertTrue(ok.reasons.any { it.code == "QUEUE" && it.textAr.contains("3") })
        assertTrue(d.snapshotFacts.any { it == "queue=3" })
    }

    @Test
    fun `row 29-4 an unreported queue is unknown and not zero, an unreported bin is not full`() {
        val d = PrintDecisionEngine.decide(a4, listOf(printer("a", queued = null, bins = listOf(ReportedBin("top")))))
        assertEquals("a", d.chosenPrinterId)
        assertTrue(d.eligible.single().reasons.any { it.code == "QUEUE_UNKNOWN" })
        assertTrue(d.snapshotFacts.any { it == "queue=unknown" })
    }

    @Test
    fun `row 29-5 capabilities keep three values: supported, unsupported and unknown`() {
        val needs = JobNeeds(pages = 2, mediaSize = "A4", colorContent = true)
        val d = PrintDecisionEngine.decide(
            needs,
            listOf(printer("no", color = false), printer("unknown", color = null), printer("yes", color = true))
        )
        assertTrue(d.rejected.single { it.printerId == "no" }.blockers.any { it.code == "COLOR_UNSUPPORTED" })
        assertEquals(setOf("unknown", "yes"), d.eligible.map { it.printerId }.toSet())
        assertEquals("yes", d.chosenPrinterId)
        assertTrue(d.snapshotFacts.isNotEmpty())
        assertTrue(PrintDecisionEngine.decide(needs, listOf(printer("unknown", color = null))).warnings.any { it.code == "COLOR_UNCONFIRMED" })
    }

    // ---- 29.9 / 29.10 / 30.8 ----------------------------------------------------------

    @Test
    fun `row 29-9 a jammed printer is replaced by an eligible alternative and the jam is named`() {
        val plan = PrintOrchestrator.plan(a4, listOf(printer("a", reasons = listOf("media-jam")), printer("b")))
        assertEquals("b", plan.decision.chosenPrinterId)
        assertTrue(plan.decision.rejected.single().blockers.isNotEmpty())
    }

    @Test
    fun `row 29-9 a busy printer shows the others as alternatives`() {
        val plan = PrintOrchestrator.plan(a4, listOf(printer("a", queued = 0), printer("b", queued = 4, state = "PROCESSING")))
        assertEquals(1, plan.alternatives.size)
        assertEquals("b", plan.alternatives.single().printerId)
        assertTrue(plan.alternatives.single().whyNotChosen.isNotBlank())
    }

    @Test
    fun `row 29-10 the explanation names the printer, the tray and each warning`() {
        val plan = PrintOrchestrator.plan(a4, listOf(printer("a", age = 600)))
        assertTrue(plan.explanation.any { it.contains("Printer a") })
        assertTrue(plan.explanation.any { it.contains("Tray 1") })
        assertTrue(plan.explanation.any { it.startsWith("تنبيه:") })
    }

    @Test
    fun `row 30-8 a busy printer is not auto picked and the idle alternative carries its reason and time`() {
        val busy = printer("a", queued = 3, state = "PROCESSING", remainingMs = 600_000L)
        val idle = printer("b", queued = 0, remainingMs = null)
        val onlyBusy = PrintDecisionEngine.decide(a4, listOf(busy))
        assertFalse(onlyBusy.autoPickAllowed)
        assertTrue(onlyBusy.needsUserConfirmation)
        val plan = PrintOrchestrator.plan(a4, listOf(busy, idle))
        assertEquals("b", plan.decision.chosenPrinterId)
        val alt = plan.alternatives.single()
        assertEquals("a", alt.printerId)
        assertTrue(alt.busy)
        assertEquals(600_000L, alt.estimatedWaitMs)
        assertTrue(alt.whyNotChosen.isNotBlank())
    }

    @Test
    fun `row 30-8 an alternative with no wait estimate says unknown and not zero`() {
        val plan = PrintOrchestrator.plan(a4, listOf(printer("a", queued = 0), printer("b", queued = 5, state = "PROCESSING")))
        assertNull(plan.alternatives.single().estimatedWaitMs)
        assertTrue(plan.alternatives.single().busy)
    }

    // ---- 30.2 hard constraints --------------------------------------------------------

    private fun rejectedCodes(needs: JobNeeds, p: PrinterSnapshot): List<String> =
        PrintDecisionEngine.decide(needs, listOf(p)).rejected.flatMap { it.blockers }.map { it.code }

    @Test
    fun `row 30-2 every listed hard constraint rejects a printer that cannot meet it`() {
        assertTrue("SIZE_UNSUPPORTED" in rejectedCodes(JobNeeds(pages = 1, mediaSize = "A3"), printer("a")))
        assertTrue("COLOR_UNSUPPORTED" in rejectedCodes(JobNeeds(pages = 1, colorContent = true), printer("a", color = false)))
        assertTrue("MEDIA_UNSUPPORTED" in rejectedCodes(JobNeeds(pages = 1, mediaType = "glossy"), printer("a")))
        assertTrue("DUPLEX_UNSUPPORTED" in rejectedCodes(JobNeeds(pages = 1, wantsDuplex = true), printer("a", duplex = false)))
        assertTrue("RESOLUTION_UNSUPPORTED" in rejectedCodes(JobNeeds(pages = 1, minDpi = 1200), printer("a", dpi = listOf(300, 600))))
        assertTrue("FINISHING_UNSUPPORTED" in rejectedCodes(JobNeeds(pages = 1, finishing = "staple"), printer("a", finishings = listOf("punch"))))
        assertTrue(
            "WEIGHT_UNSUPPORTED" in rejectedCodes(
                JobNeeds(pages = 1, mediaWeightGsm = 200),
                printer("a", trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60, mediaWeightGsm = 80)))
            )
        )
        assertTrue("PRINTER_OFFLINE" in rejectedCodes(a4, printer("a", reachable = false)))
        assertTrue(rejectedCodes(a4, printer("a", reasons = listOf("cover-open"))).any { it.startsWith("STATE_") })
    }

    @Test
    fun `row 30-2 a constraint the printer never reported is unknown and does not reject`() {
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, minDpi = 1200, finishing = "staple", collate = true),
            listOf(printer("a", dpi = null, finishings = null))
        )
        assertEquals("a", d.chosenPrinterId)
        assertTrue(d.warnings.any { it.code == "RESOLUTION_UNCONFIRMED" })
        assertTrue(d.warnings.any { it.code == "FINISHING_UNCONFIRMED" })
    }

    // ---- 30.3 / 30.7 soft objectives ---------------------------------------------------

    @Test
    fun `row 30-3 queue, wait estimate, freshness, protocol and preference move the score and never reject`() {
        fun score(p: PrinterSnapshot, policy: DecisionPolicy = DecisionPolicy()) =
            PrintDecisionEngine.decide(a4, listOf(p), policy).eligible.single().score
        val base = score(printer("a"))
        assertTrue(score(printer("a", queued = 5)) < base)
        assertTrue(score(printer("a", remainingMs = 1_200_000L)) < base)
        assertTrue(score(printer("a", age = 900)) < base)
        assertTrue(score(printer("a", protocol = "LPD")) < base)
        assertTrue(score(printer("a"), DecisionPolicy(preferredPrinterId = "a")) > base)
        assertTrue(score(printer("a", isDefault = true)) > base)
        assertTrue(PrintDecisionEngine.decide(a4, listOf(printer("a", queued = 10, remainingMs = 99_000_000L, age = 9000))).rejected.isEmpty())
    }

    @Test
    fun `row 30-3 the user priority moves the weights and not the hard constraints`() {
        assertTrue(DecisionWeights.forPriority(PrintPriority.SPEED).queue > DecisionWeights.DEFAULT.queue)
        assertTrue(DecisionWeights.forPriority(PrintPriority.COST).resources > DecisionWeights.DEFAULT.resources)
        val d = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, mediaSize = "A3"),
            listOf(printer("a")),
            DecisionPolicy(weights = DecisionWeights.forPriority(PrintPriority.SPEED))
        )
        assertNull(d.chosenPrinterId)
    }

    @Test
    fun `row 30-7 the printer wait estimate is labelled an estimate and a missing one is not a short wait`() {
        val withEstimate = PrintDecisionEngine.decide(a4, listOf(printer("a", queued = 2, remainingMs = 300_000L)))
        val reason = withEstimate.eligible.single().reasons.single { it.code == "QUEUE_ESTIMATE" }
        assertTrue(reason.textAr.contains("تقدير"))
        assertTrue(reason.textAr.contains("5"))
        val without = PrintDecisionEngine.decide(a4, listOf(printer("a", queued = 2, remainingMs = null)))
        assertTrue(without.eligible.single().reasons.none { it.code == "QUEUE_ESTIMATE" })
        assertTrue(without.snapshotFacts.any { it == "queueEstimateMs=unknown" })
        assertTrue(withEstimate.snapshotFacts.any { it == "queue=2" })
    }

    // ---- 30.9 / 30.11 ------------------------------------------------------------------

    private fun twoPrinters() = listOf(printer("a", isDefault = true, protocol = "IPPS"), printer("b", protocol = "LPD", age = 400))

    @Test
    fun `row 30-9 automatic move needs the user policy and a journal entry that was never sent`() {
        val store = InMemoryCheckpointStore()
        val journal = JobCheckpointJournal(store)
        val noPolicy = PrintOrchestrator.plan(a4, twoPrinters())
        assertEquals("AUTO_SWITCH_NOT_ALLOWED", PrintOrchestrator.mayMoveAutomatically(noPolicy, journal, "k1")?.code)

        val plan = PrintOrchestrator.plan(a4, twoPrinters(), DecisionPolicy(allowAutoSwitchWhenBusy = true))
        assertTrue(plan.canSwitchAutomatically)
        assertEquals("JOB_NOT_RECORDED", PrintOrchestrator.mayMoveAutomatically(plan, journal, "k1")?.code)

        assertTrue(journal.begin("k1", "a") is BeginDecision.Proceed)
        assertNull(PrintOrchestrator.mayMoveAutomatically(plan, journal, "k1"))

        journal.markSending("k1")
        assertEquals("JOB_ALREADY_SENT", PrintOrchestrator.mayMoveAutomatically(plan, journal, "k1")?.code)
    }

    @Test
    fun `row 30-11 a pool keeps every member's identity, blockers and snapshot separate`() {
        val members = listOf(printer("a"), printer("b", reasons = listOf("media-jam")), printer("c", queued = 6))
        val pool = PrintOrchestrator.pool("office", members)
        assertEquals("office", pool.id)
        assertEquals(listOf("a", "b", "c"), pool.members.map { it.printerId })
        val all = PrintOrchestrator.poolCandidates(pool, a4)
        assertEquals(setOf("a", "b", "c"), all.map { it.printerId }.toSet())
        assertTrue(all.single { it.printerId == "b" }.blockers.isNotEmpty())
        assertTrue(all.filter { it.printerId != "b" }.all { it.blockers.isEmpty() })
        assertEquals(6, pool.members.single { it.printerId == "c" }.queuedJobs)
    }

    // ---- 35.1 / 35.2 / 35.3 ------------------------------------------------------------

    @Test
    fun `row 35-1 the recommendation explains printer, tray, alternative and that scores are relative`() {
        val plan = PrintOrchestrator.plan(a4, listOf(printer("a", queued = 0), printer("b", queued = 10)))
        assertTrue(plan.explanation.any { it.contains("Printer a") })
        assertTrue(plan.explanation.any { it.contains("Tray 1") })
        assertTrue(plan.explanation.any { it.startsWith("بديل:") && it.contains("Printer b") })
        assertTrue(plan.explanation.any { it.contains("ترتيب نسبي") })
    }

    @Test
    fun `row 35-2 rules and constraints exclude, weighted scoring orders the rest`() {
        val d = PrintDecisionEngine.decide(
            a4,
            listOf(printer("jam", reasons = listOf("media-jam")), printer("slow", queued = 8), printer("fast", queued = 0))
        )
        assertEquals(listOf("fast", "slow"), d.eligible.map { it.printerId })
        assertTrue(d.eligible[0].score > d.eligible[1].score)
        assertEquals(listOf("jam"), d.rejected.map { it.printerId })
    }

    @Test
    fun `row 35-3 shortest expected job first inside a band, priority and due time respected`() {
        fun job(id: String, p: JobPriority, seq: Long, notBefore: Long = 0L) =
            QueuedJob(id, "a", p, notBefore, seq, QueuedJobState.QUEUED)
        val scheduler = PrintQueueScheduler(mapOf("long" to 600_000L, "short" to 30_000L, "hi" to 900_000L, "later" to 1_000L))
        val waiting = listOf(job("long", JobPriority.NORMAL, 1), job("short", JobPriority.NORMAL, 2), job("later", JobPriority.NORMAL, 3, notBefore = 5_000L))
        assertEquals("short", scheduler.nextJobId("a", waiting, nowMs = 0L))
        assertEquals("hi", scheduler.nextJobId("a", waiting + job("hi", JobPriority.HIGH, 4), nowMs = 0L))
        assertNull(scheduler.nextJobId("b", waiting, nowMs = 0L))
    }
}
