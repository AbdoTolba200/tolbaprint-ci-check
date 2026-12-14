package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class OfficePrintPlanTest {

    private fun zip(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            parts.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    private val xlsx = zip(
        "xl/workbook.xml" to "<workbook><sheets><sheet name=\"Totals\" sheetId=\"1\"/></sheets></workbook>",
        "xl/sharedStrings.xml" to "<sst><si><t>Item</t></si><si><t>Total</t></si></sst>",
        "xl/worksheets/sheet1.xml" to "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row><row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>Paper</t></is></c><c r=\"B2\"><v>42</v></c></row></sheetData></worksheet>"
    )
    private val pptx = zip(
        "ppt/slides/slide1.xml" to "<p:sld><a:p><a:r><a:t>Quarterly review</a:t></a:r></a:p></p:sld>",
        "ppt/slides/slide2.xml" to "<p:sld><a:p><a:r><a:t>Next steps</a:t></a:r></a:p></p:sld>"
    )
    private val docx = zip(
        "word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Hello letter</w:t></w:r></w:p></w:body></w:document>"
    )
    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    private val pptxMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation"

    @Test
    fun `a sheet on a pdf printer is a converted pdf, and the text route is what a printer with neither takes`() {
        // 8.25: this printer advertises PDF and not the sheet's own MIME, so the route is Converted - the
        // app lays the sheet out itself and says so. The old expectation here (Refused) described a build
        // that had no converted route at all; the behaviour changed on purpose, and the plan now answers
        // with the route the decision named instead of calling the file "not an office file".
        val route = OfficePrintPlan.route("q3.xlsx", PrinterProtocol.IPP, true, listOf("application/pdf"))
        assertTrue(route is OfficePrintPlan.Route.Converted)
        assertEquals("application/pdf", (route as OfficePrintPlan.Route.Converted).mime)
        val converted = OfficePrintPlan.prepare("q3.xlsx", xlsx, PrinterProtocol.IPP, true, listOf("application/pdf"))
        converted as OfficePrintPlan.Plan.Converted
        assertEquals("application/pdf", converted.mime)
        assertEquals(OfficePrintPlan.CONVERTED_NOTE, converted.jobMessage)
        assertTrue(OfficePrintPlan.noteFor(route).isNotEmpty())

        // 38.21: the text route still exists, and still refuses until the question is answered. A printer
        // that advertises neither the sheet's MIME nor PDF is the case that reaches it.
        assertTrue(
            OfficePrintPlan.prepare("q3.xlsx", xlsx, PrinterProtocol.IPP, true, emptyList())
                is OfficePrintPlan.Plan.Refused
        )
        val plan = OfficePrintPlan.prepare(
            "q3.xlsx", xlsx, PrinterProtocol.IPP, true, emptyList(), textApproved = true
        )
        plan as OfficePrintPlan.Plan.Text
        assertTrue(plan.text.contains("Totals"))
        assertTrue(plan.text.contains("Item\tTotal"))
        assertTrue(plan.text.contains("Paper\t42"))
        // 38.21: the job carries the extractor's own note, which names the tab-separated cells.
        assertEquals(DocumentTextExtractor.extract(DocumentTypeRouter.Kind.SHEET, xlsx).note, plan.jobMessage)
    }

    @Test
    fun `a slide deck reaches a job as text in slide order`() {
        val plan = OfficePrintPlan.prepare("deck.pptx", pptx, PrinterProtocol.RAW, true, emptyList(), textApproved = true)
        plan as OfficePrintPlan.Plan.Text
        assertTrue(plan.text.indexOf("Quarterly review") in 0 until plan.text.indexOf("Next steps"))
    }

    @Test
    fun `a printer advertising the office mime gets the original bytes and the job says so`() {
        val plan = OfficePrintPlan.prepare("q3.xlsx", xlsx, PrinterProtocol.IPP, true, listOf("application/pdf", xlsxMime.uppercase()))
        plan as OfficePrintPlan.Plan.Native
        assertEquals(xlsxMime, plan.mime)
        assertEquals(OfficePrintPlan.NATIVE_NOTE, plan.jobMessage)
        val deck = OfficePrintPlan.prepare("deck.pptx", pptx, PrinterProtocol.IPP, true, listOf(pptxMime))
        assertEquals(pptxMime, (deck as OfficePrintPlan.Plan.Native).mime)
        val letter = OfficePrintPlan.prepare("a.docx", docx, PrinterProtocol.IPP, true,
            listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertTrue(letter is OfficePrintPlan.Plan.Native)
    }

    @Test
    fun `a printer advertising a different office mime falls back to text`() {
        val plan = OfficePrintPlan.prepare("q3.xlsx", xlsx, PrinterProtocol.IPP, true, listOf(pptxMime), textApproved = true)
        assertTrue(plan is OfficePrintPlan.Plan.Text)
    }

    @Test
    fun `native is only for ipp on the network`() {
        assertTrue(
            OfficePrintPlan.prepare("q3.xlsx", xlsx, PrinterProtocol.RAW, true, listOf(xlsxMime), textApproved = true)
                is OfficePrintPlan.Plan.Text
        )
        assertTrue(
            OfficePrintPlan.prepare("q3.xlsx", xlsx, PrinterProtocol.IPP, false, listOf(xlsxMime), textApproved = true)
                is OfficePrintPlan.Plan.Text
        )
    }

    @Test
    fun `docx still prints as text and non office files are untouched`() {
        val plan = OfficePrintPlan.prepare("a.docx", docx, PrinterProtocol.IPP, true, emptyList(), textApproved = true)
        assertTrue((plan as OfficePrintPlan.Plan.Text).text.contains("Hello letter"))
        assertTrue(OfficePrintPlan.prepare("a.pdf", ByteArray(4), PrinterProtocol.IPP, true, emptyList()) is OfficePrintPlan.Plan.NotOffice)
    }

    @Test
    fun `legacy binary formats with no extractor are refused unless the printer advertises them`() {
        val refused = OfficePrintPlan.prepare("old.xls", ByteArray(8), PrinterProtocol.IPP, true, emptyList())
        assertEquals("NO_EXTRACTOR_FOR_XLS", (refused as OfficePrintPlan.Plan.Refused).reason)
        val native = OfficePrintPlan.prepare("old.ppt", ByteArray(8), PrinterProtocol.IPP, true, listOf("application/vnd.ms-powerpoint"))
        assertTrue(native is OfficePrintPlan.Plan.Native)
    }

    @Test
    fun `advertised formats are read from the stored capabilities and absent means empty`() {
        assertEquals(listOf("application/pdf", xlsxMime),
            OfficePrintPlan.advertisedFormats("{\"ippDocumentFormats\":[\"application/pdf\",\" $xlsxMime \"]}"))
        assertTrue(OfficePrintPlan.advertisedFormats("{}").isEmpty())
        assertTrue(OfficePrintPlan.advertisedFormats("").isEmpty())
    }

    @Test
    fun `the repository send path uses the plan and no longer refuses sheets and slides`() {
        val src = listOf("src/main/java", "app/src/main/java").map { File(it, "com/mtolba/printerhubpro/repo/PrinterRepository.kt") }
            .first { it.exists() }.readText()
        assertTrue(src.contains("OfficePrintPlan.prepare("))
        assertTrue(src.contains("nativeMime ?: guessMimeType(name, bytes)"))
        assertTrue(!src.contains("UnsupportedOfficeFormat.parse"))
    }


    /**
     * Gradle runs unit tests from app/, so a repository-relative path is either here or one level
     * up; a plain checkout runs them from the repository root. Same locator as RecoveryReachTest.
     */
    private fun source(relative: String): File {
        val file = listOf(File(relative), File("../$relative"), File("app/$relative"))
            .firstOrNull { it.isFile }
        assertNotNull("guard must load $relative from ${File(".").absolutePath}", file)
        return file!!
    }

    @Test
    fun `the route and the note are the same decision prepare makes`() {
        // Native: the printer advertised the MIME, so the route is the original bytes and the note
        // is the one the job will carry.
        val nativeRoute = OfficePrintPlan.route("q3.xlsx", PrinterProtocol.IPP, true, listOf(xlsxMime))
        assertTrue(nativeRoute is OfficePrintPlan.Route.Native)
        assertEquals(OfficePrintPlan.NATIVE_NOTE, OfficePrintPlan.noteFor(nativeRoute))
        val nativePlan = OfficePrintPlan.prepare("q3.xlsx", xlsx, PrinterProtocol.IPP, true, listOf(xlsxMime))
        nativePlan as OfficePrintPlan.Plan.Native
        assertEquals(OfficePrintPlan.noteFor(nativeRoute), nativePlan.jobMessage)

        // Text: the printer did not advertise it, so the note and the job both say text only.
        // 38.21: under the ask policy the note carries the question as well, so the pair that has one
        // sentence and no question is the policy that already says print the text.
        val textRoute = OfficePrintPlan.route(
            "q3.xlsx", PrinterProtocol.RAW, true, listOf("application/pdf"), OfficePrintPlan.FallbackPolicy.SEND_TEXT
        )
        assertTrue(textRoute is OfficePrintPlan.Route.Text)
        assertEquals(OfficePrintPlan.TEXT_NOTE, OfficePrintPlan.noteFor(textRoute))
        // The ask policy says the same thing and then asks, which is the one place the two differ.
        assertEquals(
            "${OfficePrintPlan.TEXT_NOTE} ${OfficePrintPlan.TEXT_ASK_NOTE}",
            OfficePrintPlan.noteFor(OfficePrintPlan.route("q3.xlsx", PrinterProtocol.RAW, true, listOf("application/pdf")))
        )
        val textPlan = OfficePrintPlan.prepare(
            "q3.xlsx", xlsx, PrinterProtocol.RAW, true, listOf("application/pdf"),
            OfficePrintPlan.FallbackPolicy.SEND_TEXT
        )
        textPlan as OfficePrintPlan.Plan.Text
        // 38.21: the screen keeps the generic sentence - it decides before the bytes are read - and the job
        // carries the extractor's own note, which says what this kind actually gave up.
        assertEquals(DocumentTextExtractor.extract(DocumentTypeRouter.Kind.SHEET, xlsx).note, textPlan.jobMessage)
    }

    @Test
    fun `a file that is not an Office document carries no note`() {
        val route = OfficePrintPlan.route("photo.jpg", PrinterProtocol.IPP, true, emptyList())
        assertTrue(route is OfficePrintPlan.Route.NotOffice)
        assertEquals("", OfficePrintPlan.noteFor(route))
        assertEquals("NOT_OFFICE", OfficePrintPlan.routeName(route))
        assertTrue(
            OfficePrintPlan.prepare("photo.jpg", byteArrayOf(1, 2, 3), PrinterProtocol.IPP, true, emptyList())
                is OfficePrintPlan.Plan.NotOffice
        )
    }

    @Test
    fun `the office note crosses the bridge instead of being composed on the screen`() {
        val contract = source("src/main/java/com/mtolba/printerhubpro/flutter/FlutterUiBridgeContract.kt").readText()
        assertTrue(contract.contains("const val METHOD_OFFICE_ROUTE_NOTE = \"officeRouteNote\""))
        val activity = source("src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
        assertTrue(activity.contains("FlutterUiBridgeContract.METHOD_OFFICE_ROUTE_NOTE ->"))
        assertTrue(activity.contains("repo.officeRouteNote("))
        val repo = source("src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").readText()
        assertTrue(repo.contains("fun officeRouteNote("))
        assertTrue(repo.contains("OfficePrintPlan.route("))
        val bridge = source("flutter_ui/lib/src/bridge/tolba_bridge.dart").readText()
        assertTrue(bridge.contains("'officeRouteNote'"))
        assertTrue(bridge.contains("Future<void> refreshOfficeNote("))
        val screen = source("flutter_ui/lib/src/screens/print_source_screen.dart").readText()
        assertTrue(screen.contains("widget.bridge.officeNote"))
    }
}
