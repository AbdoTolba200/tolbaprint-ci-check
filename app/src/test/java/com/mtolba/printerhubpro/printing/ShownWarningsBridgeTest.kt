package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 7b3: the bridge payload for shownWarnings. These tests are deliberately about the parsing, because
 * a MethodChannel silently ignores a key nobody reads: that is where the no-op lived.
 */
class ShownWarningsBridgeTest {

    private fun decision(printerId: String) = PrintDecision(
        chosenPrinterId = printerId,
        chosenPrinterName = "Printer $printerId",
        eligible = emptyList(),
        rejected = emptyList(),
        tray = TrayDecision("t1", "Tray 1", emptyList(), null),
        duplex = false,
        color = false,
        warnings = listOf(Reason("TRAY_LOW", "ورق منخفض", "snmp")),
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = false,
        autoPickAllowed = true,
        confidence = FactConfidence.REPORTED
    )

    @Test
    fun `maps with printer ids are parsed`() {
        val parsed = PrintDecisionRevalidation.ShownWarning.fromBridge(
            listOf(mapOf("printerId" to "pA", "code" to "TRAY_LOW"))
        )
        assertEquals(listOf(PrintDecisionRevalidation.ShownWarning("pA", "TRAY_LOW")), parsed)
    }

    @Test
    fun `an entry without a printer id is dropped, never attributed to the revalidated printer`() {
        // 7b4: the fallback was the bare-list bug one layer down: the Activity passes the printer the
        // user just switched to, so an id-less code silenced that printer's own warning.
        val parsed = PrintDecisionRevalidation.ShownWarning.fromBridge(listOf(mapOf("code" to "TRAY_LOW")))
        assertTrue(parsed.isEmpty())
    }

    @Test
    fun `the Activity reads the real argument keys`() {
        val args = mapOf(
            com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract.ARG_SHOWN_WARNINGS to
                listOf(mapOf("printerId" to "pA", "code" to "TRAY_LOW")),
            com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract.ARG_PREVIOUSLY_NEEDS_CONFIRMATION to true
        )
        assertEquals(
            listOf(PrintDecisionRevalidation.ShownWarning("pA", "TRAY_LOW")),
            PrintDecisionRevalidation.RevalidationArgs.shownWarnings(args)
        )
        assertTrue(PrintDecisionRevalidation.RevalidationArgs.previouslyNeedsConfirmation(args))
    }

    @Test
    fun `absent arguments read as nothing acknowledged`() {
        assertTrue(PrintDecisionRevalidation.RevalidationArgs.shownWarnings(emptyMap<Any, Any>()).isEmpty())
        assertFalse(PrintDecisionRevalidation.RevalidationArgs.previouslyNeedsConfirmation(emptyMap<Any, Any>()))
    }

    @Test
    fun `an absent list parses to nothing, which re-asks`() {
        assertTrue(PrintDecisionRevalidation.ShownWarning.fromBridge(null).isEmpty())
        assertTrue(PrintDecisionRevalidation.ShownWarning.fromBridge(emptyList<Any>()).isEmpty())
    }

    @Test
    fun `entries without a code are dropped, and junk is not fatal`() {
        val parsed = PrintDecisionRevalidation.ShownWarning.fromBridge(
            listOf(
                mapOf("printerId" to "pA"), "not a map", mapOf("code" to "  "),
                mapOf("printerId" to "pA", "code" to "TRAY_LOW")
            )
        )
        assertEquals(listOf("TRAY_LOW"), parsed.map { it.code })
    }

    @Test
    fun `acknowledging a code on printer A does not silence printer B`() {
        val shown = PrintDecisionRevalidation.ShownWarning.fromBridge(
            listOf(mapOf("printerId" to "pA", "code" to "TRAY_LOW"))
        )
        val previous = PrintDecisionRevalidation.fromUi(
            printerId = "pB", printerName = "Printer B", trayId = "t1", trayName = "Tray 1",
            duplex = false, color = false, shownWarnings = shown
        )
        val result = PrintDecisionRevalidation.compare(previous, decision("pB"))
        assertTrue("B must re-ask about its own low tray", result.mustReaskUser)
        assertTrue(result.changes.any { it.code == "TRAY_LOW" })
    }

    @Test
    fun `the same printer acknowledged once still does not re-ask`() {
        val shown = PrintDecisionRevalidation.ShownWarning.fromBridge(
            listOf(mapOf("printerId" to "pA", "code" to "TRAY_LOW"))
        )
        val previous = PrintDecisionRevalidation.fromUi(
            printerId = "pA", printerName = "Printer A", trayId = "t1", trayName = "Tray 1",
            duplex = false, color = false, shownWarnings = shown
        )
        val result = PrintDecisionRevalidation.compare(previous, decision("pA"))
        assertFalse(result.mustReaskUser)
        assertTrue(result.valid)
    }
}
