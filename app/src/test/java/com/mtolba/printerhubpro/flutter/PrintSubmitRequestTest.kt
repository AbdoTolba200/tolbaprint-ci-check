package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.PrintJourney
import com.mtolba.printerhubpro.printing.TraceIdRules
import io.flutter.plugin.common.MethodCall
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Row 37.2, link two: a tap arrives from Flutter on the MethodChannel and becomes the printer id and the
 * request id the rest of the flow is looked up by.
 *
 * Before this the rules lived in a branch of a 6000-line activity and could only be reached with the
 * activity, the Flutter engine and a real channel, so link two was not observable from a JVM test at all.
 * These call the same object the activity now delegates to, with a real MethodCall.
 */
class PrintSubmitRequestTest {

    private val written = mutableListOf<String>()
    private var original: ((String) -> Unit)? = null

    @Before
    fun setUp() {
        original = PrintJourney.writer
        PrintJourney.clear()
        written.clear()
        PrintJourney.writer = { line -> written += line }
    }

    @After
    fun tearDown() {
        PrintJourney.writer = original ?: {}
        PrintJourney.clear()
    }

    private fun call(vararg args: Pair<String, Any?>) = MethodCall("submitPrintPlan", args.toMap())

    /**
     * Mutation that must make it fail: reading the printer from anywhere but the call, dropping the
     * journey line, or minting an id when the UI already named one.
     */
    @Test
    fun `the tap becomes the printer id and the request id the flow uses`() {
        val parsed = PrintSubmitRequest.parse(
            call(
                FlutterUiBridgeContract.ARG_PRINTER_ID to "p-1",
                FlutterUiBridgeContract.ARG_REQUEST_TRACE_ID to "UI_PRINT-1700000000000-abcdef12"
            )
        )

        assertEquals("p-1", parsed.printerId)
        assertEquals("UI_PRINT-1700000000000-abcdef12", parsed.requestTraceId)
        assertEquals(1, written.size)
        val line = written.single()
        assertTrue(line, "journey=UI_PRINT-1700000000000-abcdef12" in line)
        assertTrue(line, "step=METHOD_CHANNEL" in line)
        assertTrue(line, "printer=p-1" in line)
    }

    /** No printer in the call is an error, not the selected printer and not an empty string. */
    @Test
    fun `a missing printer id is an error and not a guess`() {
        val thrown = runCatching { PrintSubmitRequest.parse(call()) }.exceptionOrNull()

        assertTrue("expected the bridge's own refusal, got $thrown", thrown is IllegalStateException)
        assertEquals("printerId is required", thrown!!.message)
        assertTrue(written.toString(), written.isEmpty())
    }

    /** A print the UI did not name gets a fresh id, and that id is usable as the journey key. */
    @Test
    fun `a blank request id gets a fresh one the journey can use`() {
        val parsed = PrintSubmitRequest.parse(call(FlutterUiBridgeContract.ARG_PRINTER_ID to "p-1"))

        assertTrue(parsed.requestTraceId, TraceIdRules.isValid(parsed.requestTraceId))
        assertTrue(parsed.requestTraceId, parsed.requestTraceId.startsWith("FLUTTER_"))
        assertEquals(1, written.size)
        assertTrue(written.single(), "step=METHOD_CHANNEL" in written.single())
    }

    /**
     * An id the journey cannot look up is passed through exactly as sent - a secure-print PIN is registered
     * under it, and rewriting it would orphan that PIN - and no journey line is written under it.
     */
    @Test
    fun `an id the journey cannot use is passed through untouched and writes no line`() {
        val parsed = PrintSubmitRequest.parse(
            call(
                FlutterUiBridgeContract.ARG_PRINTER_ID to "p-1",
                FlutterUiBridgeContract.ARG_REQUEST_TRACE_ID to "bad id!"
            )
        )

        assertEquals("bad id!", parsed.requestTraceId)
        assertTrue(written.toString(), written.isEmpty())
    }
}
