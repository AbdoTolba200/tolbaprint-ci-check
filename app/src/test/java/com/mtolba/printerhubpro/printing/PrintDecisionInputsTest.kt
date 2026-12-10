package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric only because org.json is an Android class; nothing here touches a database or network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrintDecisionInputsTest {

    private fun device(
        id: String = "p1",
        trayJson: String = "[]",
        inkJson: String = "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}",
        colorModes: String = "",
        duplexModes: String = "",
        status: String = "IDLE",
        reachability: String = "REACHABLE",
        online: String = "ONLINE",
        trayTruth: String = "NOT_REPORTED",
        lastSeen: Long = 0L,
        capabilitiesJson: String = ""
    ) = PrinterDevice(
        id = id,
        name = "Printer $id",
        ip = "192.168.1.10",
        status = status,
        reachabilityTruth = reachability,
        onlineTruth = online,
        trayTruth = trayTruth,
        trayStatusJson = trayJson,
        inkLevelsJson = inkJson,
        supportedColorModes = colorModes,
        supportedDuplexModes = duplexModes,
        lastSeen = lastSeen,
        capabilitiesJson = capabilitiesJson
    )

    @Test
    fun `trays and output bins are split and -1 stays unknown`() {
        val json = """
            [
              {"source":"Tray 1","state":"READY","levelPercent":40,"sourceProtocol":"SNMP","mediaName":"A4","mediaType":"plain"},
              {"source":"Tray 2","state":"NOT_REPORTED","levelPercent":-1,"sourceProtocol":"IPP"},
              {"kind":"output","name":"Bin 1","state":"NEAR_FULL","freePercent":-1,"sourceProtocol":"IPP"}
            ]
        """.trimIndent()
        val snapshot = PrintDecisionInputs.snapshot(device(trayJson = json), nowMs = 10_000L)
        assertEquals(2, snapshot.trays.size)
        assertEquals(1, snapshot.outputBins.size)
        val tray1 = snapshot.trays.first { it.name == "Tray 1" }
        assertEquals("A4", tray1.mediaSize)
        assertEquals("plain", tray1.mediaType)
        assertEquals(40, tray1.levelPercent)
        assertEquals(true, tray1.ready)
        val tray2 = snapshot.trays.first { it.name == "Tray 2" }
        assertNull(tray2.levelPercent)
        assertNull(tray2.mediaSize)
        assertNull(tray2.ready)
        assertNull(snapshot.outputBins.single().freePercent)
        assertEquals("NEAR_FULL", snapshot.outputBins.single().state)
    }

    @Test
    fun `unreported ink is skipped instead of reported as zero`() {
        val snapshot = PrintDecisionInputs.snapshot(device(inkJson = "{\"K\":80,\"C\":-1,\"M\":0,\"Y\":-1}"))
        assertEquals(2, snapshot.supplies.size)
        assertEquals(80, snapshot.supplies.first { it.channel == "K" }.levelPercent)
        assertEquals(0, snapshot.supplies.first { it.channel == "M" }.levelPercent)
        assertFalse(snapshot.supplies.any { it.channel == "C" })
    }

    @Test
    fun `v2 channel array is read with its kind`() {
        val json = """
            {"channels":[
              {"channel":"K","level":55,"kind":"toner","source":"SNMP"},
              {"channel":"drum","level":30,"kind":"drum","source":"SNMP"},
              {"channel":"C","level":-1,"kind":"ink"}
            ]}
        """.trimIndent()
        val snapshot = PrintDecisionInputs.snapshot(device(inkJson = json))
        assertEquals(2, snapshot.supplies.size)
        assertEquals(SupplyKind.TONER, snapshot.supplies.first { it.channel == "K" }.kind)
        assertEquals(SupplyKind.DRUM, snapshot.supplies.first { it.channel == "drum" }.kind)
        assertNull(snapshot.supplies.firstOrNull { it.channel == "C" })
    }

    @Test
    fun `capability tokens decide colour and duplex honestly`() {
        val colour = PrintDecisionInputs.snapshot(device(colorModes = "COLOR,MONOCHROME", duplexModes = "SIMPLEX,DUPLEX"))
        assertEquals(true, colour.supportsColor)
        assertEquals(true, colour.supportsDuplex)

        val mono = PrintDecisionInputs.snapshot(device(colorModes = "MONOCHROME", duplexModes = "SIMPLEX"))
        assertEquals(false, mono.supportsColor)
        assertEquals(false, mono.supportsDuplex)

        val unknown = PrintDecisionInputs.snapshot(device(colorModes = "", duplexModes = "AUTO"))
        assertNull(unknown.supportsColor)
        assertNull(unknown.supportsDuplex)
    }

    @Test
    fun `offline and empty tray become hard state reasons`() {
        val snapshot = PrintDecisionInputs.snapshot(
            device(status = "OFFLINE", reachability = "UNREACHABLE", online = "OFFLINE", trayTruth = "EMPTY")
        )
        assertEquals(false, snapshot.reachable)
        assertTrue(snapshot.stateReasons.contains("offline"))
        assertTrue(snapshot.stateReasons.contains("media-empty"))
        val decision = PrintDecisionEngine.decide(JobNeeds(pages = 1), listOf(snapshot))
        assertNull(decision.chosenPrinterId)
        assertTrue(decision.rejected.single().blockers.any { it.code == "PRINTER_OFFLINE" })
    }

    @Test
    fun `snapshot age comes from lastSeen`() {
        val snapshot = PrintDecisionInputs.snapshot(device(lastSeen = 1_000L), nowMs = 61_000L)
        assertEquals(60L, snapshot.snapshotAgeSeconds)
        // The engine's default threshold is 120s; the point here is that the age it scores comes
        // from lastSeen, so the policy is tightened instead of moving the clock.
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 1),
            listOf(snapshot),
            DecisionPolicy(staleAfterSeconds = 30)
        )
        assertTrue(decision.warnings.any { it.code == "STALE_STATE" })
    }

    @Test
    fun `two saved printers produce one explained decision`() {
        val mono = PrintDecisionInputs.snapshot(device(id = "mono", colorModes = "MONOCHROME"), nowMs = 1_000L)
        val colour = PrintDecisionInputs.snapshot(device(id = "colour", colorModes = "COLOR"), nowMs = 1_000L)
        val decision = PrintDecisionEngine.decide(
            JobNeeds(pages = 4, colorContent = true),
            listOf(mono, colour)
        )
        assertEquals("colour", decision.chosenPrinterId)
        assertTrue(decision.explanation.isNotEmpty())
        assertTrue(decision.snapshotFacts.isNotEmpty())
    }

    /**
     * 6.28-6.33 / 29.12 / 32.5: the finishings the capability payload carries become the snapshot's
     * reported finishings, and a printer that reported none keeps null. Null is "not reported" and
     * refuses nothing, so the two cases must not collapse into one.
     */
    @Test
    fun `reported finishings reach the snapshot and absence stays unknown`() {
        val reported = PrintDecisionInputs.snapshot(
            device(capabilitiesJson = "{\"finishings-supported\":[\"staple\",\"punch\"]}"),
            nowMs = 1_000L
        )
        assertEquals(listOf("staple", "punch"), reported.supportedFinishings)

        val silent = PrintDecisionInputs.snapshot(device(), nowMs = 1_000L)
        assertNull(silent.supportedFinishings)
    }

    /**
     * The join this patch exists for, end to end: one capability payload in, one compatibility finding
     * out. A printer that reports staple passes a stapling job; a printer that reports punch and no
     * staple refuses it. Both printers reported finishing, so neither answer is the "unknown" branch.
     */
    @Test
    fun `a stapling job is allowed only on a printer that reported staple`() {
        val stapler = PrintDecisionInputs.snapshot(
            device(id = "stapler", capabilitiesJson = "{\"finishings-supported\":[\"staple\",\"punch\"]}"),
            nowMs = 1_000L
        )
        val puncher = PrintDecisionInputs.snapshot(
            device(id = "puncher", capabilitiesJson = "{\"finishings-supported\":[\"punch\"]}"),
            nowMs = 1_000L
        )
        val facts = DocumentFacts(totalPages = 2)
        val stapling = PrintSettings(finishing = "staple")
        fun capsOf(snapshot: PrinterSnapshot) = PrinterCaps(
            finishings = snapshot.supportedFinishings?.map { it.trim().lowercase() }?.toSet()
        )
        assertEquals(
            emptyList<String>(),
            PrintCompatibility.check(stapling, capsOf(stapler), facts).map { it.code }
        )
        assertEquals(
            listOf("FINISHING_UNSUPPORTED"),
            PrintCompatibility.check(stapling, capsOf(puncher), facts).map { it.code }
        )
    }
}
