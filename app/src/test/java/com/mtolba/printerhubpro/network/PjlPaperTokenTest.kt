package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.PrintJobOverrides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 6.3 on the RAW/PJL path: a size the enum can name goes out under PJL's own name for it, and a job
 * that chose no size sends no PAPER line at all.
 *
 * The print dialog's side of 6.3 (which sizes are offered, and whether the answer survives the trip
 * back) is covered in PrintServiceMappingTest and the IPP plan in PrintServicePlanConsistencyTest.
 * PJL is the one transport that carries a fixed token per size, so it is the only place where
 * widening [PaperSize] can change what a printer actually reads: A6, JISB5, LEDGER and TABLOID were
 * added to the enum for the dialog, and nothing asserted that their tokens go out, that the names
 * PJL already knew are unchanged, or that "printer default" still sends nothing rather than an
 * empty value. An empty value is the defect shape this transport was fixed for.
 */
class PjlPaperTokenTest {

    private fun payload(
        paperSize: PaperSize = PaperSize.A4,
        paperSizeWire: String = ""
    ) = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = paperSize,
        paperSizeWire = paperSizeWire,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "Normal"
    )

    private fun prefix(p: PrintPayload): String =
        String(PrinterNetworkTools.buildPjlPrefix(p, DocumentLanguage.UNKNOWN), Charsets.US_ASCII)

    /** The PAPER line the printer would read, without its line terminator, or null if there is none. */
    private fun paperLine(text: String): String? =
        text.lines().map { it.trimEnd() }.firstOrNull { it.startsWith("@PJL SET PAPER=") }

    @Test
    fun `every size the enum names goes out under its own PJL token`() {
        val expected = mapOf(
            PaperSize.A4 to "A4",
            PaperSize.A3 to "A3",
            PaperSize.A5 to "A5",
            PaperSize.A6 to "A6",
            PaperSize.B5 to "B5",
            PaperSize.JIS_B5 to "JISB5",
            PaperSize.LETTER to "LETTER",
            PaperSize.LEGAL to "LEGAL",
            PaperSize.LEDGER to "LEDGER",
            PaperSize.TABLOID to "TABLOID"
        )
        expected.forEach { (size, token) ->
            val text = prefix(payload(paperSize = size))
            assertEquals("$size must reach the printer as $token: $text", "@PJL SET PAPER=$token", paperLine(text))
            // Exactly one line: a second one would be a second decision about the same sheet.
            assertEquals("$size sent more than one PAPER line: $text", 1, text.split("@PJL SET PAPER=").size - 1)
        }
    }

    @Test
    fun `the printer default sends no PAPER line, not an empty one`() {
        // PaperSize.UNKNOWN means "nobody chose a size and the printer reported none". The line is
        // omitted so the device uses its own setting; "@PJL SET PAPER=" with nothing after it is a
        // malformed command and a different thing to ask for.
        val text = prefix(payload(paperSize = PaperSize.UNKNOWN))
        assertNull("a printer-default size must send no PAPER line: $text", paperLine(text))
        assertFalse("not even an empty value: $text", text.contains("@PJL SET PAPER"))
    }

    @Test
    fun `a job that chose no size sends no PAPER line either`() {
        // The same rule from the other door: a preset on "printer default" with no per-job override
        // never picked a size, and PrintJobOverrides documents that a null field means "this job did
        // not choose it" rather than defaulting to something.
        val preset = payload(paperSize = PaperSize.UNKNOWN)
        val text = prefix(PrintJobOverrides().applyTo(preset))
        assertNull("a job with no size choice must send no PAPER line: $text", paperLine(text))

        // The override path is live: choosing a size there does reach the printer under its token.
        val chosen = prefix(PrintJobOverrides(paperSize = PaperSize.LEDGER).applyTo(preset))
        assertEquals("@PJL SET PAPER=LEDGER", paperLine(chosen))
    }

    @Test
    fun `a size PJL has no name for is left out rather than sent as a value it cannot read`() {
        // A printer-reported size the enum cannot name now round-trips in paperSizeWire. That keyword
        // is the registry's (PWG 5101.1), not a PJL PAPER name, so PJL has nothing to send for it; the
        // job prints on the device's own setting, which is what an unparseable token would fall back
        // to anyway.
        val text = prefix(payload(paperSize = PaperSize.UNKNOWN, paperSizeWire = "custom_100x150mm"))
        assertNull("PJL cannot name a custom registry size: $text", paperLine(text))
    }
}
