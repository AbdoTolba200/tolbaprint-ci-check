package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 8.31/8.32: .xlsb joins the legacy binaries, and the zip rule does not swallow it.
 *
 * BIFF12 is a zip container, so a PK signature says nothing about whether the file is a modern package,
 * which is why the extension decides before the sniff for this one. It also has no xl/worksheets part,
 * so extractSheet would fall back to readable runs and print binary, the same lie in a new place; the
 * send plan therefore refuses it as text exactly like .xls, and sends the original bytes only when the
 * printer advertises the MIME.
 *
 * Written, not compiled, not run.
 */
class XlsbLegacyVerdictTest {

    private val xlsbMime = "application/vnd.ms-excel.sheet.binary.macroEnabled.12"
    private val zipHead = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)

    @Test
    fun `an xlsb is refused as text by the send plan and named by the verdict`() {
        val route = OfficePrintPlan.route("book.xlsb", PrinterProtocol.IPP, true, emptyList())
        assertTrue("an .xlsb must not reach a text job, was $route", route is OfficePrintPlan.Route.Refused)
        assertEquals("NO_EXTRACTOR_FOR_XLSB", (route as OfficePrintPlan.Route.Refused).reason)

        val verdict = SourceFormatPolicy.classify("book.xlsb", xlsbMime)
        assertEquals(SourceFormatPolicy.Status.PRINTABLE_TEXT_ONLY, verdict.status)
        assertTrue("the label must name XLSB, was: ${verdict.label}", verdict.label.contains("XLSB"))
        assertTrue("the note must say it cannot be read, was: ${verdict.note}", verdict.note.contains("لا يمكن قراءة"))
    }

    @Test
    fun `the zip signature does not turn an xlsb into a modern package`() {
        // Same zip head, two names: the extension decides, so only the xlsx keeps the ordinary verdict.
        val xlsb = SourceFormatPolicy.classify("book.xlsb", xlsbMime, zipHead)
        assertTrue("an .xlsb over zip bytes is still a legacy binary, was: ${xlsb.label}", xlsb.label.contains("XLSB"))
        assertEquals(SourceFormatPolicy.legacyBinaryNote(xlsb.label), xlsb.note)

        val xlsx = SourceFormatPolicy.classify("q3.xlsx", "", zipHead)
        assertEquals(DocumentTypeRouter.Kind.SHEET.label, xlsx.label)
        assertEquals(SourceFormatPolicy.noteFor(DocumentTypeRouter.Kind.SHEET), xlsx.note)
    }

    @Test
    fun `an xlsb prints only when the printer advertises it`() {
        val native = OfficePrintPlan.route("book.xlsb", PrinterProtocol.IPP, true, listOf(xlsbMime))
        assertTrue(native is OfficePrintPlan.Route.Native)
        assertEquals(xlsbMime, (native as OfficePrintPlan.Route.Native).mime)
        // A RAW printer has no document-format to carry it, so there it stays refused.
        assertTrue(
            OfficePrintPlan.route("book.xlsb", PrinterProtocol.RAW, true, listOf(xlsbMime))
                is OfficePrintPlan.Route.Refused
        )
    }
}
