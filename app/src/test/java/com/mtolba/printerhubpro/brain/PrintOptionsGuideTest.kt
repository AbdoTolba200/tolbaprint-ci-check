package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The options guide, against a printer that reports strings and one that reports nothing.
 * Plain JUnit: nothing here touches Android, a model or the network.
 */
class PrintOptionsGuideTest {

    private fun facts(
        sizes: String = "",
        sources: String = "",
        colors: String = "",
        duplex: String = "",
        qualities: String = ""
    ) = PrinterFacts(
        id = "p1",
        supportedPaperSources = sources,
        supportedPaperSizes = sizes,
        supportedColorModes = colors,
        supportedDuplexModes = duplex,
        supportedQualities = qualities,
        online = PrinterOnlineState.ONLINE,
        paperIssue = false,
        lowToner = false,
        recommendedProtocol = PrinterProtocol.AUTO,
        readiness = -1
    )

    private fun family(guide: PrintOptionsGuide.Guide, key: String) =
        guide.families.first { it.key == key }.entries.associateBy { it.value }

    @Test
    fun everyFamilyIsPresentInTheSetupOrder() {
        val guide = PrintOptionsGuide.explain(facts())
        assertEquals(PrintOptionsGuide.FAMILY_KEYS, guide.families.map { it.key })
        assertEquals(
            listOf("paperSize", "paperSource", "colorMode", "duplexMode", "quality"),
            guide.families.map { it.key }
        )
    }

    /** A printer that reported nothing must not be read as "supports everything". */
    @Test
    fun nothingReportedIsNeverReadAsSupport() {
        val guide = PrintOptionsGuide.explain(facts())
        for (key in listOf("paperSize", "paperSource", "colorMode", "duplexMode")) {
            val entries = family(guide, key)
            assertTrue(key, entries.isNotEmpty())
            assertTrue(key, entries.values.all { it.state == PrintOptionsGuide.State.NOT_REPORTED })
            assertTrue(key, entries.values.all { it.sentAs == it.value })
        }
    }

    @Test
    fun monoOnlyPrinterChangesColourAndKeepsMono() {
        val entries = family(PrintOptionsGuide.explain(facts(colors = "MONO")), "colorMode")
        assertEquals(PrintOptionsGuide.State.CHANGED, entries.getValue("COLOR").state)
        assertEquals("MONO", entries.getValue("COLOR").sentAs)
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("MONO").state)
        // The validator has no rule against AUTO: it stays as it is, and the guide says only that.
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("AUTO").state)
    }

    @Test
    fun printerWithoutTwoSidedSupportChangesBothDuplexEdges() {
        val entries = family(PrintOptionsGuide.explain(facts(duplex = "one-sided")), "duplexMode")
        assertEquals(PrintOptionsGuide.State.CHANGED, entries.getValue("DUPLEX_LONG").state)
        assertEquals("SIMPLEX", entries.getValue("DUPLEX_LONG").sentAs)
        assertEquals("SIMPLEX", entries.getValue("DUPLEX_SHORT").sentAs)
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("SIMPLEX").state)
    }

    @Test
    fun twoSidedSupportLeavesBothEdgesAlone() {
        val entries = family(PrintOptionsGuide.explain(facts(duplex = "two-sided-long-edge,two-sided-short-edge")), "duplexMode")
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("DUPLEX_LONG").state)
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("DUPLEX_SHORT").state)
    }

    /** A size the printer did not list is never replaced by another size: the app leaves it to the printer. */
    @Test
    fun sizesThePrinterDidNotListFallBackToThePrinterDeciding() {
        val entries = family(PrintOptionsGuide.explain(facts(sizes = "A4")), "paperSize")
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("A4").state)
        for (missing in listOf("LETTER", "LEGAL", "A5")) {
            assertEquals(missing, PrintOptionsGuide.State.NOT_LISTED, entries.getValue(missing).state)
            assertEquals(missing, "UNKNOWN", entries.getValue(missing).sentAs)
        }
        // UNKNOWN is "let the printer decide", not a size the guide offers as a pick.
        assertTrue("UNKNOWN" !in entries)
    }

    @Test
    fun rawIppTokenForA4StillCountsAsA4() {
        val entries = family(PrintOptionsGuide.explain(facts(sizes = "iso_a4_210x297mm")), "paperSize")
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("A4").state)
    }

    /** A list the app cannot read is still a list: the value is not claimed and no size is invented. */
    @Test
    fun unreadableSizeListIsNotReadAsSupport() {
        val entries = family(PrintOptionsGuide.explain(facts(sizes = "custom_42")), "paperSize")
        assertTrue(entries.values.all { it.state == PrintOptionsGuide.State.NOT_LISTED })
    }

    @Test
    fun namedTraysAreKeptAndTheOthersFallBackToAuto() {
        val entries = family(PrintOptionsGuide.explain(facts(sources = "tray1,mp")), "paperSource")
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("TRAY1").state)
        assertEquals(PrintOptionsGuide.State.UNCHANGED, entries.getValue("MP").state)
        assertEquals(PrintOptionsGuide.State.CHANGED, entries.getValue("TRAY2").state)
        assertEquals("AUTO", entries.getValue("TRAY2").sentAs)
    }

    @Test
    fun qualityIsListedButNeverClaimed() {
        val entries = family(PrintOptionsGuide.explain(facts(qualities = "DRAFT,HIGH")), "quality")
        assertEquals(setOf("DRAFT", "NORMAL", "HIGH"), entries.keys)
        assertTrue(entries.values.all { it.state == PrintOptionsGuide.State.NOT_CHECKED })
    }

    @Test
    fun finishingIsAlwaysListedAsUnavailable() {
        val guide = PrintOptionsGuide.explain(facts())
        assertEquals(listOf("staple", "punch", "bind"), guide.finishing)
    }

    @Test
    fun guideIsStableForTheSamePrinter() {
        val one = PrintOptionsGuide.explain(facts(sizes = "A4,letter", colors = "MONO,COLOR"))
        val two = PrintOptionsGuide.explain(facts(sizes = "A4,letter", colors = "MONO,COLOR"))
        assertEquals(one, two)
    }

    /** Every entry names a value the app itself can set: no printer token, no invented option. */
    @Test
    fun entriesAreOnlyValuesTheAppCanSet() {
        val guide = PrintOptionsGuide.explain(facts(sizes = "iso_a4_210x297mm,na_letter", sources = "tray-1,bypass", colors = "monochrome"))
        // The expected sets are written out rather than derived, so they pin the list - but they were
        // stale: PaperSize gained A3, A6, B5, JIS_B5, LEDGER and TABLOID, and PaperSource gained MANUAL,
        // after this test was written. The guide lists every value the app can set, which is the whole
        // point of the test, so the expectation follows the enums and not the other way round.
        assertEquals(
            setOf("A4", "A3", "A5", "A6", "B5", "JIS_B5", "LETTER", "LEGAL", "LEDGER", "TABLOID"),
            family(guide, "paperSize").keys
        )
        assertEquals(setOf("AUTO", "TRAY1", "TRAY2", "MP", "MANUAL"), family(guide, "paperSource").keys)
        assertEquals(setOf("AUTO", "MONO", "COLOR"), family(guide, "colorMode").keys)
        assertEquals(setOf("AUTO", "SIMPLEX", "DUPLEX_LONG", "DUPLEX_SHORT"), family(guide, "duplexMode").keys)
    }
}
