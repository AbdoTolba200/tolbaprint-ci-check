package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrintDecisionEngineTest {

    private fun tray(
        id: String,
        name: String,
        size: String? = "A4",
        type: String? = "plain",
        level: Int? = 80,
        ready: Boolean? = true
    ) = ReportedTray(
        id = id, name = name, mediaSize = size, mediaType = type,
        levelPercent = level, ready = ready, source = "SNMP prtInputTable", ageSeconds = 5
    )

    private fun printer(
        id: String,
        name: String = id,
        protocol: String = "IPP",
        reachable: Boolean? = true,
        state: String = "IDLE",
        reasons: List<String> = emptyList(),
        trays: List<ReportedTray> = listOf(tray("$id-t1", "Tray 1")),
        supplies: List<ReportedSupply> = listOf(ReportedSupply("K", SupplyKind.TONER, 80, "SNMP", 5)),
        color: Boolean? = true,
        duplex: Boolean? = true,
        sizes: List<String>? = listOf("A4", "Letter"),
        mediaTypes: List<String>? = listOf("plain", "photo"),
        queued: Int? = 0,
        isDefault: Boolean = false,
        age: Long = 10,
        finishings: List<String>? = null
    ) = PrinterSnapshot(
        printerId = id, displayName = name, protocol = protocol, reachable = reachable,
        operationalState = state, stateReasons = reasons, trays = trays, supplies = supplies,
        supportedMediaSizes = sizes, supportedMediaTypes = mediaTypes,
        supportsColor = color, supportsDuplex = duplex, queuedJobs = queued,
        isDefault = isDefault, stateSource = "IPP get-printer-attributes", capabilitySource = "IPP get-printer-attributes",
        snapshotAgeSeconds = age, supportedFinishings = finishings
    )

    @Test
    fun `colour job skips a mono printer and picks the colour one`() {
        val mono = printer("p1", "Mono", color = false)
        val colour = printer("p2", "Colour", color = true)
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 3, colorContent = true, mediaSize = "A4"),
            listOf(mono, colour)
        )
        assertEquals("p2", decision.chosenPrinterId)
        assertEquals(1, decision.rejected.size)
        assertEquals("p1", decision.rejected.first().printerId)
        assertTrue(decision.rejected.first().blockers.any { it.code == "COLOR_UNSUPPORTED" })
    }

    @Test
    fun `unreachable printer is rejected`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            listOf(printer("off", "Off", reachable = false), printer("on", "On"))
        )
        assertEquals("on", decision.chosenPrinterId)
        assertTrue(decision.rejected.single().blockers.any { it.code == "PRINTER_OFFLINE" })
    }

    @Test
    fun `a hard stop state blocks the printer`() {
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            listOf(printer("jammed", "Jammed", reasons = listOf("media-jam")), printer("ok", "Ok"))
        )
        assertEquals("ok", decision.chosenPrinterId)
        val stop = decision.rejected.single().blockers.firstOrNull { it.code == "STATE_BLOCKS_PRINTING" }
        assertNotNull(stop)
        assertEquals("media-jam", stop!!.params?.get("state"))
    }

    @Test
    fun `required A4 with only Letter trays is rejected`() {
        val letterOnly = printer(
            "p1", "LetterOnly",
            trays = listOf(tray("t1", "Tray 1", size = "Letter")),
            sizes = listOf("Letter")
        )
        val a4 = printer("p2", "A4", trays = listOf(tray("t2", "Tray 1", size = "A4")))
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 2, mediaSize = "A4"), listOf(letterOnly, a4))
        assertEquals("p2", decision.chosenPrinterId)
        assertEquals("p1", decision.rejected.single().printerId)
        assertTrue(decision.rejected.single().blockers.any { it.code == "SIZE_UNSUPPORTED" || it.code == "NO_TRAY_WITH_SIZE" })
    }

    @Test
    fun `tray with the requested size and more paper is chosen`() {
        val p = printer(
            "p1", "P1",
            trays = listOf(
                tray("t-letter", "Tray 2", size = "Letter", level = 90),
                tray("t-a4", "Tray 1", size = "A4", level = 40),
                tray("t-a4b", "Tray 3", size = "A4", level = 70)
            )
        )
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 5, mediaSize = "A4"), listOf(p))
        assertEquals("t-a4b", decision.tray.trayId)
        assertEquals("Tray 3", decision.tray.trayName)
        assertNull(decision.tray.warning)
    }

    @Test
    fun `a job that asks for no size takes the printer's own tray`() {
        // The other side of gate run 48218091749: a printer reporting one A4 tray must be able to print a
        // job that never named a size. UNKNOWN is "as the printer says", so the needs carry no size at
        // all - and a printer that answered must not be refused for the size nobody asked for.
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 1, mediaSize = null), listOf(printer("p1", "P1")))
        assertEquals("p1", decision.chosenPrinterId)
        assertEquals("p1-t1", decision.tray.trayId)
        assertFalse(decision.warnings.any { it.code == "NO_MATCHING_TRAY" })
        assertFalse(decision.needsUserConfirmation)
    }

    @Test
    fun `trays that report no size leave the tray open and ask the user`() {
        val p = printer(
            "p1", "P1",
            trays = listOf(tray("t1", "Tray 1", size = null, type = null, level = null)),
            sizes = null // capability unknown and no tray reports a size: nothing to reject on
        )
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 5, mediaSize = "A4"), listOf(p))
        assertEquals("p1", decision.chosenPrinterId)
        assertNull(decision.tray.trayId)
        assertNotNull(decision.tray.warning)
        assertTrue(decision.needsUserConfirmation)
        assertTrue(decision.warnings.any { it.code == "TRAYS_NOT_REPORTED" || it.code == "NO_MATCHING_TRAY" })
    }

    @Test
    fun `trays reporting only Letter reject an A4 job when capability is unknown`() {
        val p = printer(
            "p1", "P1",
            trays = listOf(tray("t1", "Tray 1", size = "Letter")),
            sizes = null
        )
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 5, mediaSize = "A4"), listOf(p))
        assertNull(decision.chosenPrinterId)
        assertTrue(decision.rejected.single().blockers.any { it.code == "NO_TRAY_WITH_SIZE" })
    }

    @Test
    fun `two printers within the tie gap require the user to choose`() {
        val a = printer("p1", "A", protocol = "IPP")
        val b = printer("p2", "B", protocol = "IPP")
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 1), listOf(a, b))
        assertFalse(decision.autoPickAllowed)
        assertTrue(decision.needsUserConfirmation)
        assertNotNull(decision.chosenPrinterId)
    }

    @Test
    fun `busy top printer is not auto swapped by default`() {
        val busy = printer("p1", "Busy", queued = 6)
        val idle = printer("p2", "Idle", queued = 0)
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 1), listOf(busy, idle))
        assertEquals("p2", decision.chosenPrinterId)
        assertTrue(decision.needsUserConfirmation)
        assertFalse(decision.autoPickAllowed)
        val relaxed = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            listOf(busy, idle),
            DecisionPolicy(allowAutoSwitchWhenBusy = true)
        )
        assertEquals("p2", relaxed.chosenPrinterId)
    }

    @Test
    fun `low black toner is reported with the number and the source`() {
        val p = printer(
            "p1", "P1",
            supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 4, "SNMP prtMarkerSupplies", 3))
        )
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 40, colorContent = false), listOf(p))
        val warning = decision.warnings.firstOrNull { it.code == "SUPPLY_LOW" }
        assertNotNull(warning)
        assertTrue(warning!!.textAr.contains("4%"))
        assertEquals("SNMP prtMarkerSupplies", warning.source)
        assertEquals("K", warning.params?.get("channel"))
        assertEquals("4", warning.params?.get("level"))
    }

    @Test
    fun `unreported supply stays unknown instead of zero`() {
        val p = printer("p1", "P1", supplies = listOf(ReportedSupply("C", SupplyKind.TONER, null, "SNMP", 3)))
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 2, colorContent = true), listOf(p))
        assertTrue(decision.warnings.any { it.code == "SUPPLY_UNKNOWN" && it.params?.get("channel") == "C" })
        assertFalse(decision.warnings.any { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "C" })
    }

    @Test
    fun `stale snapshot is flagged and lowers confidence`() {
        val p = printer("p1", "P1", age = 900)
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 2), listOf(p))
        assertTrue(decision.warnings.any { it.code == "STALE_STATE" })
        assertEquals(FactConfidence.REPORTED, decision.confidence)
        assertTrue(decision.needsUserConfirmation)
    }

    @Test
    fun `no printer at all is an honest unknown`() {
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 1), emptyList())
        assertNull(decision.chosenPrinterId)
        assertEquals(FactConfidence.UNKNOWN, decision.confidence)
        assertTrue(decision.needsUserConfirmation)
        assertTrue(decision.explanation.isNotEmpty())
    }

    @Test
    fun `snapshot facts keep source and age for audit`() {
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 1, mediaSize = "A4"), listOf(printer("p1", "P1")))
        assertTrue(decision.snapshotFacts.any { it.contains("source=IPP get-printer-attributes") })
        assertTrue(decision.snapshotFacts.any { it.contains("age=10s") })
        assertTrue(decision.snapshotFacts.any { it.startsWith("chosenTray=") })
    }

    @Test
    fun `ranking is deterministic when scores tie`() {
        val first = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            listOf(printer("p1", "Alpha"), printer("p2", "Beta"))
        )
        val second = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            listOf(printer("p2", "Beta"), printer("p1", "Alpha"))
        )
        assertEquals(first.chosenPrinterId, second.chosenPrinterId)
        assertEquals("p1", first.chosenPrinterId)
    }

    @Test
    fun `a finishing the printer did not report rejects that printer`() {
        // 30.2: a reported list that does not contain the wanted finishing is a hard constraint, so
        // the printer is refused for this job rather than annotated. Asserted as the printer not
        // being chosen, not merely as the code appearing somewhere.
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, finishing = "staple"),
            listOf(printer("punch-only", "Punch only", finishings = listOf("punch")))
        )
        assertNull(decision.chosenPrinterId)
        assertEquals(1, decision.rejected.size)
        assertEquals("punch-only", decision.rejected.single().printerId)
        assertTrue(
            decision.rejected.single().blockers.any { it.code == "FINISHING_UNSUPPORTED" }
        )
    }

    @Test
    fun `a printer that reported no finishings stays usable and says so`() {
        // 30.2, the rule the whole finishing chain rests on: a printer that said nothing about
        // finishings is unknown, not a mismatch. It stays chosen, nothing blocks it, and the person
        // is told the result is unconfirmed instead.
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 1, finishing = "staple"),
            listOf(printer("silent", "Silent", finishings = null))
        )
        assertEquals("silent", decision.chosenPrinterId)
        assertTrue(
            "a printer that reported nothing must not be rejected for it",
            decision.rejected.none { r -> r.blockers.any { it.code == "FINISHING_UNSUPPORTED" } }
        )
        assertTrue(
            "the person must be told the finishing is unconfirmed",
            decision.warnings.any { it.code == "FINISHING_UNCONFIRMED" }
        )
    }

    /// Row 50.97, first half: shape is not composition. The regex below catches a hyphenated key, but
    /// SUPPLY_LOW_K and CAPABILITY_CATALOG_MODEL pass it - which is why nine tests went on asserting
    /// composed keys and none of them looked wrong. So: every reason the engine emits must be one of the
    /// literals the engine declares.
    @Test
    fun `every reason carries a declared literal key and the values its sentence needs`() {
        val allJammed = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            listOf(printer("jammed", "Jammed", reasons = listOf("media-jam")))
        )
        val lowSupply = PrintDecisionEngine.decide(
            JobNeeds(pages = 40, colorContent = false),
            listOf(printer("p1", "P1", supplies = listOf(ReportedSupply("K", SupplyKind.TONER, 4, "SNMP", 3))))
        )
        val unknownSupply = PrintDecisionEngine.decide(
            JobNeeds(pages = 2, colorContent = true),
            listOf(printer("p2", "P2", supplies = listOf(ReportedSupply("C", SupplyKind.TONER, null, "SNMP", 3))))
        )
        val reasons = listOf(allJammed, lowSupply, unknownSupply).flatMap { decision ->
            decision.rejected.flatMap { it.blockers } + decision.warnings
        }
        assertTrue(reasons.isNotEmpty())
        val literal = Regex("^[A-Z][A-Z0-9]*(_[A-Z0-9]+)*$")
        reasons.forEach { reason ->
            assertTrue("a code built at its call site cannot be worded: ${reason.code}", literal.matches(reason.code))
            assertTrue("${reason.code} is not declared in REASON_CODES", reason.code in PrintDecisionEngine.REASON_CODES)
        }
        assertTrue(reasons.any { it.code == "STATE_BLOCKS_PRINTING" && it.params?.get("state") == "media-jam" })
        assertTrue(reasons.any { it.code == "PRINTER_REJECTED" && it.params?.get("printer") == "Jammed" })
        assertTrue(reasons.any { it.code == "SUPPLY_LOW" && it.params?.get("channel") == "K" })
        assertTrue(reasons.any { it.code == "SUPPLY_UNKNOWN" && it.params?.get("channel") == "C" })
    }

    /// Row 50.97, second half: a call site that goes back to interpolation fails here, because the literal
    /// it builds contains a `$` and is not a declared member. This is the ratchet that would have caught the
    /// whole family a week ago.
    @Test
    fun `no Reason call site composes its code`() {
        val codes = Regex("Reason\\(\\s*\"([^\"]*)\"")
            .findAll(engineSource())
            .map { it.groupValues[1] }
            .toList()
        assertTrue("no Reason call sites found - the scan is wrong, not the code", codes.size > 20)
        codes.forEach { code ->
            assertFalse("a Reason call site composes its code: $code", code.contains('$'))
            assertTrue("$code is not declared in REASON_CODES", code in PrintDecisionEngine.REASON_CODES)
        }
    }

    /// The engine's own source, found from wherever the test runs rather than assumed.
    private fun engineSource(): String {
        val relative = "src/main/java/com/mtolba/printerhubpro/printing/PrintDecisionEngine.kt"
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        throw AssertionError("PrintDecisionEngine.kt not found from ${File("").absolutePath}")
    }
}
