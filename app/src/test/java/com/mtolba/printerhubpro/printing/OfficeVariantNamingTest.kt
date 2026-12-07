package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 8.31/8.32: the Office variants that are the same package as a format already handled.
 *
 * A .docm, .dotx, .xlsm, .xltx, .pptm, .potx, .ott, .ots and .otp is the same container as the plain
 * format, with the same parts: word/document.xml, xl/worksheets/sheetN.xml, ppt/slides/slideN.xml and
 * content.xml. The extractors in DocumentTextExtractor read those parts by name, so extraction was
 * never the missing piece; the extension and MIME were missing from DocumentTypeRouter and from
 * OfficePrintPlan.FORMATS. Without them the router answered "archive" (the user was told the app
 * prints the list of file names inside) while the send path treated the file as not-an-Office-file
 * and shipped the raw zip bytes to the printer. Both halves of that are what these tests pin.
 *
 * xlsb is a different case and is not in the router's extension map at all: it is binary BIFF12, not the
 * OOXML package, so there is no XML part for the extractor to read and naming it a sheet would promise
 * text nobody can read. It is named in OfficePrintPlan.FORMATS with hasExtractor=false instead, which
 * makes the send path refuse it openly rather than ship the raw zip bytes; XlsbLegacyVerdictTest pins
 * that side.
 *
 * Written, not compiled, not run.
 */
@RunWith(RobolectricTestRunner::class)
class OfficeVariantNamingTest {

    private fun zip(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            parts.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    private val docm = zip(
        "word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Macro letter</w:t></w:r></w:p></w:body></w:document>"
    )
    private val pptm = zip(
        "ppt/slides/slide1.xml" to "<p:sld><a:p><a:r><a:t>Macro slide</a:t></a:r></a:p></p:sld>"
    )
    private val xlsm = zip(
        "xl/workbook.xml" to "<workbook><sheets><sheet name=\"Totals\" sheetId=\"1\"/></sheets></workbook>",
        "xl/worksheets/sheet1.xml" to "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>Paper</t></is></c></row></sheetData></worksheet>"
    )
    private val ott = zip(
        "content.xml" to "<office:document-content><office:body><text:p>Template body</text:p></office:body></office:document-content>"
    )

    private val docmMime = "application/vnd.ms-word.document.macroEnabled.12"
    private val xlsmMime = "application/vnd.ms-excel.sheet.macroEnabled.12"

    @Test
    fun `a macro-enabled or template file reaches a job as text, not as raw bytes`() {
        val cases = listOf(
            Triple("letter.docm", docm, "Macro letter"),
            Triple("deck.pptm", pptm, "Macro slide"),
            Triple("q3.xlsm", xlsm, "Paper"),
            Triple("letter.ott", ott, "Template body")
        )
        cases.forEach { (name, bytes, marker) ->
            val route = OfficePrintPlan.route(name, PrinterProtocol.IPP, true, emptyList())
            assertTrue("$name must be a text route, was $route", route is OfficePrintPlan.Route.Text)
            // 38.21: the text route prints only once the answer exists; the send path always has one.
            val plan = OfficePrintPlan.prepare(name, bytes, PrinterProtocol.IPP, true, emptyList(), textApproved = true)
            assertTrue("$name must reach a job as text, was $plan", plan is OfficePrintPlan.Plan.Text)
            val text = (plan as OfficePrintPlan.Plan.Text).text
            assertTrue("$name text must carry its own content, was: $text", text.contains(marker))
            assertTrue(
                "$name must carry the extractor's own note, was: ${plan.jobMessage}",
                plan.jobMessage != OfficePrintPlan.TEXT_NOTE
            )
        }
    }

    @Test
    fun `the pre-send verdict names the variant instead of calling it an archive`() {
        val kinds = mapOf(
            "letter.docm" to DocumentTypeRouter.Kind.WORD,
            "letter.dotx" to DocumentTypeRouter.Kind.WORD,
            "deck.pptm" to DocumentTypeRouter.Kind.SLIDES,
            "deck.potx" to DocumentTypeRouter.Kind.SLIDES,
            "q3.xlsm" to DocumentTypeRouter.Kind.SHEET,
            "q3.xltx" to DocumentTypeRouter.Kind.SHEET,
            "letter.ott" to DocumentTypeRouter.Kind.OPEN_DOCUMENT,
            "sheet.ots" to DocumentTypeRouter.Kind.OPEN_DOCUMENT,
            "deck.otp" to DocumentTypeRouter.Kind.OPEN_DOCUMENT
        )
        kinds.forEach { (name, kind) ->
            assertEquals(name, kind, DocumentTypeRouter.plan(name, "", ByteArray(0)).kind)
        }
        // The MIME alone answers the same way, for a file that arrived with no usable name.
        assertEquals(DocumentTypeRouter.Kind.WORD, DocumentTypeRouter.plan("shared-file", docmMime, ByteArray(0)).kind)
        assertEquals(DocumentTypeRouter.Kind.SHEET, DocumentTypeRouter.plan("shared-file", xlsmMime, ByteArray(0)).kind)
    }

    @Test
    fun `a printer that advertises the variant mime gets the original bytes`() {
        val route = OfficePrintPlan.route("letter.docm", PrinterProtocol.IPP, true, listOf(docmMime))
        assertTrue(route is OfficePrintPlan.Route.Native)
        assertEquals(docmMime, (route as OfficePrintPlan.Route.Native).mime)
        val plan = OfficePrintPlan.prepare("q3.xlsm", xlsm, PrinterProtocol.IPP, true, listOf(xlsmMime))
        assertEquals(xlsmMime, (plan as OfficePrintPlan.Plan.Native).mime)
        assertEquals(OfficePrintPlan.NATIVE_NOTE, plan.jobMessage)
    }

    @Test
    fun `xlsb is not named as a sheet and is refused by name instead of shipped raw`() {
        // Not a sheet: BIFF12 has no xl/worksheets part, so a sheet kind would make the router and the
        // preview promise text the extractor cannot read.
        assertTrue(DocumentTypeRouter.plan("book.xlsb", "", ByteArray(0)).kind != DocumentTypeRouter.Kind.SHEET)
        // And not NotOffice either. NotOffice means "not an Office file, send the bytes as they are",
        // which is what shipped a zip of binary to the printer; the refusal names the format instead.
        val route = OfficePrintPlan.route("book.xlsb", PrinterProtocol.IPP, true, emptyList())
        assertTrue("an .xlsb must be a named refusal, was $route", route is OfficePrintPlan.Route.Refused)
        assertEquals("NO_EXTRACTOR_FOR_XLSB", (route as OfficePrintPlan.Route.Refused).reason)
    }
}
