package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.ErrorTelemetryState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterOnlineState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The status summary against every state the app can parse. Plain JUnit: nothing here touches
 * Android, a model or the network.
 */
class PrinterStatusSummaryTest {

    private fun facts(
        online: PrinterOnlineState = PrinterOnlineState.ONLINE,
        paper: PaperTelemetryState = PaperTelemetryState.READY,
        toner: ConsumableState = ConsumableState.OK,
        error: ErrorTelemetryState = ErrorTelemetryState.NONE
    ) = PrinterStatusSummary.StatusFacts(online, paper, toner, error)

    private fun headline(f: PrinterStatusSummary.StatusFacts) =
        PrinterStatusSummary.explain(f).headline

    @Test
    fun everythingReportedAndFineIsReady() {
        assertEquals("ready", headline(facts()))
        assertEquals("ready", headline(facts(online = PrinterOnlineState.BUSY)))
    }

    /** Nothing prints until the paper is freed, so a jam is the first thing worth saying. */
    @Test
    fun aJamComesBeforeEverythingElseThatStillConnects() {
        assertEquals("paperJammed", headline(facts(paper = PaperTelemetryState.JAMMED)))
        assertEquals(
            "paperJammed",
            headline(facts(paper = PaperTelemetryState.JAMMED, toner = ConsumableState.EMPTY))
        )
        assertEquals(
            "paperJammed",
            headline(facts(paper = PaperTelemetryState.JAMMED, error = ErrorTelemetryState.ERROR))
        )
    }

    /** An unreachable printer comes first: the other readings are from the last time it answered. */
    @Test
    fun unreachableComesBeforeEveryOtherReading() {
        assertEquals("offline", headline(facts(online = PrinterOnlineState.OFFLINE)))
        assertEquals(
            "offline",
            headline(facts(online = PrinterOnlineState.OFFLINE, paper = PaperTelemetryState.JAMMED))
        )
        assertEquals(
            "offline",
            headline(facts(online = PrinterOnlineState.OFFLINE, toner = ConsumableState.EMPTY))
        )
    }

    @Test
    fun emptyBeatsLowAndLowBeatsReady() {
        assertEquals("paperEmpty", headline(facts(paper = PaperTelemetryState.EMPTY)))
        assertEquals("paperLow", headline(facts(paper = PaperTelemetryState.LOW)))
        assertEquals("tonerEmpty", headline(facts(toner = ConsumableState.EMPTY)))
        assertEquals("tonerLow", headline(facts(toner = ConsumableState.LOW)))
    }

    @Test
    fun aReportedErrorAndAWarningKeepTheirPlace() {
        assertEquals("error", headline(facts(error = ErrorTelemetryState.ERROR)))
        assertEquals(
            "error",
            headline(facts(error = ErrorTelemetryState.ERROR, paper = PaperTelemetryState.LOW))
        )
        assertEquals("warning", headline(facts(error = ErrorTelemetryState.WARNING)))
        // A low supply is the more precise answer: errorState() reads the health text, where the
        // word "low" parses as a warning, so a low drawer or cartridge also shows up as a warning.
        assertEquals(
            "tonerLow",
            headline(facts(error = ErrorTelemetryState.WARNING, toner = ConsumableState.LOW))
        )
        assertEquals(
            "warning",
            headline(facts(error = ErrorTelemetryState.WARNING, online = PrinterOnlineState.DEGRADED))
        )
    }

    @Test
    fun lowPerformanceIsItsOwnAnswer() {
        assertEquals("degraded", headline(facts(online = PrinterOnlineState.DEGRADED)))
    }

    /** Ready is a claim the app has to be able to back: one missing reading is not ready. */
    @Test
    fun oneMissingReadingIsPartlyReportedNotReady() {
        assertEquals(
            "partlyReported",
            headline(facts(paper = PaperTelemetryState.NOT_REPORTED))
        )
        assertEquals(
            "partlyReported",
            headline(facts(toner = ConsumableState.NOT_REPORTED))
        )
        assertEquals(
            "partlyReported",
            headline(facts(toner = ConsumableState.UNSUPPORTED))
        )
        assertEquals(
            "partlyReported",
            headline(facts(error = ErrorTelemetryState.NOT_REPORTED))
        )
        assertEquals(
            "partlyReported",
            headline(facts(error = ErrorTelemetryState.UNKNOWN))
        )
    }

    /** A printer nobody has reached and that reported nothing is unknown, never ready. */
    @Test
    fun nothingKnownIsUnknown() {
        assertEquals(
            "unknown",
            headline(
                facts(
                    online = PrinterOnlineState.NOT_REPORTED,
                    paper = PaperTelemetryState.NOT_REPORTED,
                    toner = ConsumableState.NOT_REPORTED,
                    error = ErrorTelemetryState.NOT_REPORTED
                )
            )
        )
        assertEquals("unknown", headline(facts(online = PrinterOnlineState.UNKNOWN)))
    }

    @Test
    fun theFourLinesAlwaysComeInTheSameOrderWithTheParsedState() {
        val summary = PrinterStatusSummary.explain(
            facts(
                online = PrinterOnlineState.ONLINE,
                paper = PaperTelemetryState.LOW,
                toner = ConsumableState.NOT_REPORTED,
                error = ErrorTelemetryState.NONE
            )
        )
        assertEquals(PrinterStatusSummary.LINE_KEYS, summary.lines.map { it.key })
        assertEquals(
            listOf("ONLINE", "LOW", "NOT_REPORTED", "NONE"),
            summary.lines.map { it.state }
        )
    }

    /** Every headline the object can produce is one the UI has a key for. */
    @Test
    fun everyHeadlineIsAKeyTheUiCanName() {
        val produced = mutableSetOf<String>()
        for (online in PrinterOnlineState.entries) {
            for (paper in PaperTelemetryState.entries) {
                for (toner in ConsumableState.entries) {
                    for (error in ErrorTelemetryState.entries) {
                        produced += headline(facts(online, paper, toner, error))
                    }
                }
            }
        }
        val known = PrinterStatusSummary.Headline.entries.map { it.key }.toSet()
        assertEquals(known, produced)
    }

    @Test
    fun summaryIsStableForTheSameState() {
        val one = PrinterStatusSummary.explain(facts(paper = PaperTelemetryState.LOW))
        val two = PrinterStatusSummary.explain(facts(paper = PaperTelemetryState.LOW))
        assertEquals(one, two)
        assertTrue(one.lines.isNotEmpty())
    }
}
