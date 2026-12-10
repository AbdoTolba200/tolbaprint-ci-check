package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.96, host half: a reason a printer was ruled out carries the code and the values its sentence
 * needs, so a screen can word it in the language it is showing, and still carries its own text for a
 * screen that does not know the code.
 *
 * Written, not compiled or run here - CI's Kotlin unit-test job is what compiles it. The Dart half is
 * row50_96_decision_reasons_test.dart, which asserts the panel words the code in both languages and
 * shows the host text for a code it does not know.
 */
class Row50_96DecisionReasonWireTest {

    private fun printer(id: String, scalings: Set<String>? = null) = PrinterSnapshot(
        printerId = id, displayName = "P$id", protocol = "IPP", reachable = true, operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "iso_a4_210x297mm", "stationery", 60, true)),
        supportedMediaSizes = listOf("iso_a4_210x297mm"), supportedMediaTypes = listOf("stationery"),
        supportsColor = true, supportsDuplex = true, queuedJobs = 0, stateSource = "ipp", capabilitySource = "ipp",
        supportedScalings = scalings, minMarginMm = null
    )

    /** The scaling blocker the engine raises when the printer listed its modes and none of them matched. */
    private fun scalingBlocker(): Reason {
        val needs = JobNeeds(pages = 3, mediaSize = "iso_a4_210x297mm", scaling = "custom", scalingPercent = 80)
        val d = PrintDecisionEngine.decide(needs, listOf(printer("a", scalings = setOf("fit", "actual"))))
        return d.rejected.single().blockers.single { it.code == "SCALING_UNSUPPORTED" }
    }

    @Test
    fun `the scaling blocker carries the mode its sentence needs`() {
        val blocker = scalingBlocker()
        assertNotNull("the blocker carries params, or the screen cannot word it", blocker.params)
        assertEquals("custom", blocker.params?.get("mode"))
    }

    @Test
    fun `the scaling blocker still carries its own sentence, word for word`() {
        val blocker = scalingBlocker()
        assertEquals("التحجيم المطلوب (custom) غير مدعوم في هذه الطابعة.", blocker.textAr)
    }

    @Test
    fun `on the wire the reason is its code, its text and its params`() {
        val wire = scalingBlocker().toWire()
        assertEquals("SCALING_UNSUPPORTED", wire["code"])
        assertEquals("التحجيم المطلوب (custom) غير مدعوم في هذه الطابعة.", wire["text"])
        assertEquals(mapOf("mode" to "custom"), wire["params"])
    }

    @Test
    fun `a code a screen does not know still arrives with its text`() {
        val wire = Reason("SOME_FUTURE_KEY", "الطابعة قالت لا لسببها.", "ipp").toWire()
        assertEquals("SOME_FUTURE_KEY", wire["code"])
        assertEquals("الطابعة قالت لا لسببها.", wire["text"])
        // Always a map, never null: the shape does not change with the reason.
        assertTrue("params is an empty map when the reason has none", wire["params"] is Map<*, *>)
        assertTrue((wire["params"] as Map<*, *>).isEmpty())
    }
}
