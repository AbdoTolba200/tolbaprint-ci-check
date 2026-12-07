package com.mtolba.printerhubpro.service

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM regression tests for the Phase 9 system PrintService mapping rules
 * (pure helpers only — no android.print classes are touched here).
 *
 * Honesty contract under test:
 *  1. Only VERIFIED-online saved printers are offered to the system print dialog;
 *     UNKNOWN/unreachable ones are never advertised.
 *  2. Capability claims come strictly from the persisted snapshot strings, with a
 *     documented minimal A4+Letter fallback when the snapshot is empty/unparsable.
 *  3. Copies/traceId/spool-name handling is deterministic and injection-safe.
 */
class PrintServiceMappingTest {

    // ---- 1. Eligibility: verified-online only ----

    @Test
    fun `printer with verified reachability is offered`() {
        assertTrue(PrintServiceMapping.shouldOfferPrinter(false, "192.168.1.50", "REACHABLE", "UNKNOWN", false))
        assertTrue(PrintServiceMapping.shouldOfferPrinter(false, "192.168.1.50", "UNKNOWN", "ONLINE", false))
        assertTrue(PrintServiceMapping.shouldOfferPrinter(false, "192.168.1.50", "UNKNOWN", "UNKNOWN", true))
    }

    @Test
    fun `unknown or unreachable printers are never offered`() {
        assertFalse(
            "UNKNOWN printers must not be advertised in the system dialog",
            PrintServiceMapping.shouldOfferPrinter(false, "192.168.1.50", "UNKNOWN", "UNKNOWN", false)
        )
        assertFalse(
            PrintServiceMapping.shouldOfferPrinter(false, "192.168.1.50", "UNREACHABLE", "OFFLINE", false)
        )
        assertFalse(
            PrintServiceMapping.shouldOfferPrinter(false, "192.168.1.50", "NOT_REPORTED", "NOT_REPORTED", false)
        )
    }

    @Test
    fun `ignored printers are never offered even when verified online`() {
        assertFalse(PrintServiceMapping.shouldOfferPrinter(true, "192.168.1.50", "REACHABLE", "ONLINE", true))
    }

    @Test
    fun `printers without an ip are never offered`() {
        assertFalse(PrintServiceMapping.shouldOfferPrinter(false, "", "REACHABLE", "ONLINE", true))
        assertFalse(PrintServiceMapping.shouldOfferPrinter(false, "   ", "REACHABLE", "ONLINE", true))
    }

    @Test
    fun `entity based eligibility matches the field based predicate`() {
        val online = PrinterDevice(
            name = "HP LaserJet",
            ip = "192.168.1.50",
            reachabilityTruth = "REACHABLE"
        )
        assertTrue(PrintServiceMapping.shouldOfferPrinter(online))

        val unverified = PrinterDevice(
            name = "Ghost",
            ip = "192.168.1.51",
            reachabilityTruth = "UNKNOWN",
            onlineTruth = "UNKNOWN",
            lastPingOk = false
        )
        assertFalse(PrintServiceMapping.shouldOfferPrinter(unverified))

        val ignoredButOnline = online.copy(ignored = true)
        assertFalse(PrintServiceMapping.shouldOfferPrinter(ignoredButOnline))
    }

    // ---- 2. Capability snapshot parsing ----

    @Test
    fun `paper size tokens keep canonical names and drop junk`() {
        assertEquals(listOf("A4", "LETTER"), PrintServiceMapping.parsePaperSizeTokens("A4,LETTER"))
        assertEquals(listOf("A4", "LEGAL", "A5"), PrintServiceMapping.parsePaperSizeTokens("A4, LEGAL,FOO,,a5,A4"))
        assertTrue("Unparsable input must yield an empty list", PrintServiceMapping.parsePaperSizeTokens("BA_R,,").isEmpty())
        assertTrue(PrintServiceMapping.parsePaperSizeTokens("").isEmpty())
    }

    @Test
    fun `empty paper size snapshot yields no sizes and the printer is not offered to the system dialog`() {
        // The framework needs at least one media size, so A4 is never invented for a printer
        // that reported none: it is left out of the system dialog instead.
        assertTrue(PrintServiceMapping.mediaSizeTokensForPrinter("").isEmpty())
        assertTrue(PrintServiceMapping.mediaSizeTokensForPrinter("unsupported-junk").isEmpty())
        assertEquals(listOf("A4", "LEGAL"), PrintServiceMapping.mediaSizeTokensForPrinter("A4,LEGAL"))
        val silent = PrinterDevice(name = "p", ip = "192.0.2.10", supportedPaperSizes = "")
        val reporting = PrinterDevice(name = "p", ip = "192.0.2.10", supportedPaperSizes = "LETTER")
        assertFalse(PrintServiceMapping.includePrinterInSession(silent))
        assertTrue(PrintServiceMapping.includePrinterInSession(reporting))
    }

    @Test
    fun `color mode claim requires an explicit COLOR token`() {
        assertTrue(PrintServiceMapping.supportsColorMode("MONO,COLOR"))
        assertFalse("AUTO is not proof of color support", PrintServiceMapping.supportsColorMode("AUTO"))
        assertFalse(PrintServiceMapping.supportsColorMode("MONO"))
        assertFalse(PrintServiceMapping.supportsColorMode(""))
    }

    @Test
    fun `duplex claims come only from explicit snapshot tokens`() {
        assertTrue(PrintServiceMapping.supportsLongEdgeDuplex("DUPLEX_LONG"))
        assertFalse(PrintServiceMapping.supportsShortEdgeDuplex("DUPLEX_LONG"))
        assertTrue(PrintServiceMapping.supportsShortEdgeDuplex("SIMPLEX,DUPLEX_SHORT"))
        assertFalse("AUTO must not claim duplex", PrintServiceMapping.supportsLongEdgeDuplex("AUTO"))
        assertFalse(PrintServiceMapping.supportsLongEdgeDuplex(""))
    }

    // ---- 3. Job submission mapping ----

    @Test
    fun `copies clamp into the repository 1 to 999 band`() {
        assertEquals(1, PrintServiceMapping.clampCopies(0))
        assertEquals(1, PrintServiceMapping.clampCopies(-3))
        assertEquals(5, PrintServiceMapping.clampCopies(5))
        assertEquals(999, PrintServiceMapping.clampCopies(5000))
    }

    @Test
    fun `trace id uses the documented PRINTSERVICE prefix`() {
        assertEquals("PRINTSERVICE_1730000000000", PrintServiceMapping.buildTraceId(1730000000000L))
        assertTrue(PrintServiceMapping.isValidTraceId(PrintServiceMapping.buildTraceId(1L)))
        assertFalse(PrintServiceMapping.isValidTraceId("PRINTSERVICE_abc"))
        assertFalse(PrintServiceMapping.isValidTraceId("OTHER_123"))
        assertFalse(PrintServiceMapping.isValidTraceId(""))
    }

    @Test
    fun `spool file names are sanitized and always end with pdf`() {
        val dangerous = PrintServiceMapping.safeSpoolFileName("../../etc/pass wd*?")
        assertTrue(dangerous.endsWith(".pdf"))
        assertFalse("Path separators must be stripped", dangerous.contains('/'))
        assertFalse(dangerous.contains(".."))
        assertEquals("job.pdf", PrintServiceMapping.safeSpoolFileName("   "))
        assertEquals("job.pdf", PrintServiceMapping.safeSpoolFileName("***"))
        assertTrue("Name must stay bounded", PrintServiceMapping.safeSpoolFileName("x".repeat(500)).length <= 84)
        assertEquals("report.pdf", PrintServiceMapping.safeSpoolFileName("report.pdf"))
    }

    // ---- 4. Truthful status mapping ----

    @Test
    fun `printer status token stays truthful`() {
        assertEquals("IDLE", PrintServiceMapping.printerStatusToken("UNKNOWN", "ONLINE"))
        assertEquals("IDLE", PrintServiceMapping.printerStatusToken("REACHABLE", "UNKNOWN"))
        assertEquals("BUSY", PrintServiceMapping.printerStatusToken("REACHABLE", "BUSY"))
        assertEquals("UNAVAILABLE", PrintServiceMapping.printerStatusToken("UNKNOWN", "OFFLINE"))
        assertEquals("UNAVAILABLE", PrintServiceMapping.printerStatusToken("UNREACHABLE", "UNKNOWN"))
        assertEquals("UNAVAILABLE", PrintServiceMapping.printerStatusToken("UNKNOWN", "UNKNOWN"))
    }

    // Spec §4.3: system-dialog PrintAttributes must reach the canonical plan.
    // PrintAttributes constants are compile-time-inlined ints, JVM-test-safe.

    @Test
    fun frameworkColorModeMapsToTruthfulValues() {
        assertEquals(
            com.mtolba.printerhubpro.model.ColorMode.COLOR,
            PrintServiceMapping.mapFrameworkColorMode(android.print.PrintAttributes.COLOR_MODE_COLOR)
        )
        assertEquals(
            com.mtolba.printerhubpro.model.ColorMode.MONO,
            PrintServiceMapping.mapFrameworkColorMode(android.print.PrintAttributes.COLOR_MODE_MONOCHROME)
        )
        assertEquals(null, PrintServiceMapping.mapFrameworkColorMode(null))
        assertEquals(null, PrintServiceMapping.mapFrameworkColorMode(999))
    }

    @Test
    fun frameworkDuplexMapsToTruthfulValues() {
        assertEquals(
            com.mtolba.printerhubpro.model.DuplexMode.DUPLEX_LONG,
            PrintServiceMapping.mapFrameworkDuplex(android.print.PrintAttributes.DUPLEX_MODE_LONG_EDGE)
        )
        assertEquals(
            com.mtolba.printerhubpro.model.DuplexMode.DUPLEX_SHORT,
            PrintServiceMapping.mapFrameworkDuplex(android.print.PrintAttributes.DUPLEX_MODE_SHORT_EDGE)
        )
        assertEquals(
            com.mtolba.printerhubpro.model.DuplexMode.SIMPLEX,
            PrintServiceMapping.mapFrameworkDuplex(android.print.PrintAttributes.DUPLEX_MODE_NONE)
        )
        assertEquals(null, PrintServiceMapping.mapFrameworkDuplex(null))
    }

    @Test
    fun frameworkMediaSizeIdsComeHomeAsASize() {
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.A4,
            PrintServiceMapping.mapFrameworkMediaSizeId("iso_a4_210x297mm")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.A3,
            PrintServiceMapping.mapFrameworkMediaSizeId("iso_a3_297x420mm")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.A5,
            PrintServiceMapping.mapFrameworkMediaSizeId("iso_a5_148x210mm")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.A6,
            PrintServiceMapping.mapFrameworkMediaSizeId("iso_a6_105x148mm")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.B5,
            PrintServiceMapping.mapFrameworkMediaSizeId("iso_b5_176x250mm")
        )
        // JIS B5 is a different size from ISO B5, and its keyword says so.
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.JIS_B5,
            PrintServiceMapping.mapFrameworkMediaSizeId("jis_b5_182x257mm")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.LETTER,
            PrintServiceMapping.mapFrameworkMediaSizeId("na_letter_8.50x11.00in")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.LEGAL,
            PrintServiceMapping.mapFrameworkMediaSizeId("na_legal_8.50x14.00in")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.LEDGER,
            PrintServiceMapping.mapFrameworkMediaSizeId("na_ledger_11x17in")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.TABLOID,
            PrintServiceMapping.mapFrameworkMediaSizeId("na_tabloid_11x17in")
        )
        // A size the enum has no name for still comes home as a size: UNKNOWN here says "the enum
        // cannot name this", not "nobody chose". The keyword itself travels in paperSizeWire, so the
        // job is asked for the size the dialog showed instead of the printer's default.
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.UNKNOWN,
            PrintServiceMapping.mapFrameworkMediaSizeId("iso_b0_1000x1414mm")
        )
        // Government letter is 8x10.5in, a PWG size of its own: sent as 8.5x11in it is a different
        // page, so it is not folded into LETTER.
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.UNKNOWN,
            PrintServiceMapping.mapFrameworkMediaSizeId("na_govt-letter_8x10.5in")
        )
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.UNKNOWN,
            PrintServiceMapping.mapFrameworkMediaSizeId("custom_max_18x36in")
        )
        // The cases that stay null are ids that name no size this job can ask for, which is what
        // "the dialog did not specify" looks like: a bare name, a name with no dimensions, and a
        // custom size with no size-name part.
        assertEquals(null, PrintServiceMapping.mapFrameworkMediaSizeId("na_govt-letter"))
        assertEquals(null, PrintServiceMapping.mapFrameworkMediaSizeId("custom-media"))
        assertEquals(null, PrintServiceMapping.mapFrameworkMediaSizeId("custom_100x150mm"))
        assertEquals(null, PrintServiceMapping.mapFrameworkMediaSizeId(null))
        assertEquals(null, PrintServiceMapping.mapFrameworkMediaSizeId(""))
    }

    @Test
    fun carryableMediaKeywordsFollowTheRegistryNotOurEnum() {
        // A size the engine's registry table knows needs no wire value of its own.
        assertEquals(null, PrintServiceMapping.carryableMediaKeyword("iso_a4_210x297mm"))
        assertEquals(null, PrintServiceMapping.carryableMediaKeyword("na_ledger_11x17in"))
        // There is no na_tabloid in PWG 5101.1: the tabloid row's self-describing name is
        // na_ledger_11x17in, so Android's NA_TABLOID id is the same sheet and the table answers for
        // it. Nothing is sent as "na_tabloid_11x17in".
        assertEquals(
            com.mtolba.printerhubpro.model.PaperSize.TABLOID,
            PrintServiceMapping.mapFrameworkMediaSizeId("na_tabloid_11x17in")
        )
        assertEquals(null, PrintServiceMapping.carryableMediaKeyword("na_tabloid_11x17in"))
        // A size no enum can name travels as the printer's own keyword.
        assertEquals(
            "na_govt-letter_8x10.5in",
            PrintServiceMapping.carryableMediaKeyword("na_govt-letter_8x10.5in")
        )
        assertEquals("custom_max_18x36in", PrintServiceMapping.carryableMediaKeyword("custom_max_18x36in"))
        // 5.1.1: a custom size is custom_<size-name>_<w>x<h><unit>, and a keyword is self-describing.
        assertEquals(null, PrintServiceMapping.carryableMediaKeyword("custom_100x150mm"))
        assertEquals(null, PrintServiceMapping.carryableMediaKeyword("custom-media"))
        assertEquals(null, PrintServiceMapping.carryableMediaKeyword(null))
        assertEquals(null, PrintServiceMapping.carryableMediaKeyword(""))
    }
}
