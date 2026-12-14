package com.mtolba.printerhubpro.office

import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfficePdfPreparationTest {
    @get:Rule val folder = TemporaryFolder()
    private val metrics = object : TextMetrics {
        override fun widthPt(text: String, sizePt: Float, bold: Boolean) = text.length * sizePt * .5f
        override fun lineHeightPt(sizePt: Float) = sizePt * 1.25f
    }

    private fun fixture(extension: String) = checkNotNull(javaClass.getResourceAsStream(
        "/fixtures/office/pdf-witness.$extension"
    )).use { it.readBytes() }

    private fun writer(
        handleDocx: (DocxDocument, File) -> OfficePdfPreparation.Rendered = { _, _ -> fail("unexpected DOCX"); error("unreachable") },
        handleXlsx: (XlsxWorkbook, File) -> OfficePdfPreparation.Rendered = { _, _ -> fail("unexpected XLSX"); error("unreachable") }
    ) = object : OfficePdfPreparation.Renderer {
        override fun docx(document: DocxDocument, output: File) = handleDocx(document, output)
        override fun xlsx(workbook: XlsxWorkbook, output: File) = handleXlsx(workbook, output)
    }

    @Test fun docxRoutePreservesBreakHeaderAndMixedRunMetadataInItsPlan() {
        val result = OfficePdfPreparation.prepare("report.DOCX", fixture("docx"), folder.root, writer(
            handleDocx = { document, file ->
                val pages = DocxLayout.plan(document, metrics).pages
                assertEquals(3, pages.size)
                assertTrue(pages.all { it.widthPt == 432f && it.heightPt == 432f })
                assertTrue(pages[0].text.contains("PAGE-BEFORE"))
                assertFalse(pages[0].text.contains("PAGE-AFTER"))
                assertTrue(pages[1].text.startsWith("PAGE-AFTER ITEM-HEADER"))
                assertTrue(pages[2].text.startsWith("ITEM-HEADER REF-HEADER VALUE-HEADER"))
                assertTrue(pages[2].text.contains("VALUE-32"))
                val line = pages[0].lines.first()
                assertEquals("تقرير Q4 لعام 2026", line.text)
                assertTrue(line.spans.any { it.text.trim() == "Q4" && it.bold && it.sizePt == 12f })
                assertTrue(line.spans.any { it.text.trim() == "2026" && it.italic && it.sizePt == 16f })
                file.writeText("%PDF-test double, not real PDF bytes")
                OfficePdfPreparation.Rendered(pages.size, emptyList())
            }
        )) as OfficePdfPreparation.Result.Ready
        assertEquals("application/pdf", result.mime)
        assertEquals(3, result.pages)
        assertEquals(listOf(result.file), folder.root.listFiles()!!.toList())
    }

    @Test fun xlsxRouteUsesCacheWithoutCalculatingAndKeepsOmissionsVisible() {
        val result = OfficePdfPreparation.prepare("ledger.xlsx", fixture("xlsx"), folder.root, writer(
            handleXlsx = { workbook, file ->
                val plan = XlsxLayout.plan(workbook, metrics)
                val page = plan.pages.single()
                assertEquals(842f, page.widthPt, .01f)
                assertEquals(595f, page.heightPt, .01f)
                assertEquals(listOf(56.25f, 93f, 45.75f, 114f), workbook.sheets.single().columns.map { it.widthPt })
                assertEquals(309f, page.frames.first().widthPt, .01f)
                assertTrue(page.text.contains("2024-01-01 12.50% 99.00"))
                assertTrue(page.text.contains("2024-01-02 50.00% =40+2"))
                assertFalse(page.text.contains("42.00"))
                val notes = plan.notes.map { it.code }
                assertTrue(XlsxNote.FORMULA_WITHOUT_CACHED_VALUE in notes)
                assertTrue(XlsxNote.FIT_TO_PAGE_NOT_APPLIED in notes)
                file.writeText("%PDF-test double, not real PDF bytes")
                OfficePdfPreparation.Rendered(plan.pages.size, notes + notes)
            }
        )) as OfficePdfPreparation.Result.Ready
        assertEquals(listOf(XlsxNote.FORMULA_WITHOUT_CACHED_VALUE, XlsxNote.FIT_TO_PAGE_NOT_APPLIED), result.notes)
    }

    @Test fun unsupportedAndMalformedNeverInvokeRendererOrCreateAFile() {
        assertSame(OfficePdfPreparation.Result.NotApplicable,
            OfficePdfPreparation.prepare("deck.pptx", fixture("docx"), folder.root, writer()))
        val refused = OfficePdfPreparation.prepare("broken.xlsx", byteArrayOf(1,2,3), folder.root, writer())
        assertTrue(refused is OfficePdfPreparation.Result.Refused)
        assertEquals(0, folder.root.list()!!.size)
    }

    @Test fun partialWriteDoesNotEscapeAndDoesNotTouchAnExistingJob() {
        val existing = folder.newFile("existing-job.pdf").also { it.writeText("keep the earlier job") }
        val result = OfficePdfPreparation.prepare("report.docx", fixture("docx"), folder.root, writer(
            handleDocx = { _, file -> file.writeText("%PDF-partial"); throw IOException("simulated write failure") }
        ))
        assertEquals(OfficePdfPreparation.Result.Refused("OFFICE_PDF_IO_FAILURE"), result)
        assertEquals("keep the earlier job", existing.readText())
        assertEquals(listOf(existing), folder.root.listFiles()!!.toList())
    }

    @Test fun emptyOutputAndZeroPagesAreNotReady() {
        val bytes = fixture("docx")
        for ((content, pages) in listOf("" to 1, "%PDF-nothing" to 0)) {
            val result = OfficePdfPreparation.prepare("report.docx", bytes, folder.root, writer(
                handleDocx = { _, file -> file.writeText(content); OfficePdfPreparation.Rendered(pages, emptyList()) }
            ))
            assertEquals(OfficePdfPreparation.Result.Refused("OFFICE_PDF_NO_OUTPUT"), result)
            assertEquals(0, folder.root.list()!!.size)
        }
    }

    @Test fun cancellationRemainsCancellationAndCleansUp() {
        try {
            OfficePdfPreparation.prepare("report.docx", fixture("docx"), folder.root, writer(
                handleDocx = { _, file -> file.writeText("%PDF-partial"); throw CancellationException("cancel") }
            ))
            fail("cancellation was swallowed")
        } catch (_: CancellationException) {
            assertEquals(0, folder.root.list()!!.size)
        }
    }
}
