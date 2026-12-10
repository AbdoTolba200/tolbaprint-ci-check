package com.mtolba.printerhubpro.printing

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec 8.2/8.3: the preview's page count is the print write's page count, because both come from
 * [TextPageLayout.lineMetrics] and [TextPageSplitter]. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
@RunWith(RobolectricTestRunner::class)
class TextPagePreviewTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun metricsHere() = TextPageLayout.lineMetrics(842, 0, 0, TextPagePreview.textPaint().fontSpacing)

    private fun fileOf(name: String, bytes: ByteArray): File = File(tmp.root, name).also { it.writeBytes(bytes) }

    private fun xlsx(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun entry(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(body.toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
            entry("xl/workbook.xml", """<workbook><sheets><sheet name="S" sheetId="1"/></sheets></workbook>""")
            entry("xl/sharedStrings.xml", """<sst><si><t>الاسم</t></si><si><t>علي</t></si></sst>""")
            entry(
                "xl/worksheets/sheet1.xml",
                """<worksheet><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c></row><row r="2"><c r="A2" t="s"><v>1</v></c></row></sheetData></worksheet>"""
            )
        }
        return out.toByteArray()
    }

    @Test
    fun `line metrics follow the font spacing and never go below one line or 14 px`() {
        assertEquals(TextPageLayout.LineMetrics(lineHeight = 23, linesPerPage = 36), TextPageLayout.lineMetrics(842, 7, 7, 20f))
        assertEquals(TextPageLayout.LineMetrics(lineHeight = 14, linesPerPage = 60), TextPageLayout.lineMetrics(842, 0, 0, 0f))
        assertEquals(TextPageLayout.LineMetrics(lineHeight = 14, linesPerPage = 1), TextPageLayout.lineMetrics(10, 20, 20, 0f))
    }

    @Test
    fun `a txt file previews as the pages the splitter makes at the print line count`() {
        val lines = (1..130).map { "line $it" }
        val file = fileOf("long.txt", lines.joinToString("\n").toByteArray(Charsets.UTF_8))
        val m = metricsHere()
        val expectedPages = TextPageSplitter.split(lines.joinToString("\n"), m.linesPerPage)

        val layout = TolbaPrintDocumentAdapter(file).previewLayout()

        assertEquals(
            TolbaPrintDocumentAdapter.PreviewLayout(
                ok = true,
                reason = "",
                pageCount = expectedPages.size,
                pageWidth = 595,
                pageHeight = 842,
                marginLeft = 0,
                marginTop = 0,
                lineHeight = m.lineHeight,
                pages = expectedPages
            ),
            layout
        )
        assertTrue("130 lines must take more than one page", layout.pageCount > 1)
    }

    @Test
    fun `a spreadsheet previews through the extractor and keeps its text`() {
        val file = fileOf("book.xlsx", xlsx())
        val layout = TolbaPrintDocumentAdapter(file).previewLayout()
        assertTrue(layout.reason, layout.ok)
        assertEquals(layout.pages.size, layout.pageCount)
        assertTrue(layout.pages.flatten().joinToString("\n").contains("علي"))
    }

    @Test
    fun `an unreadable file answers a failed layout with its reason and no pages`() {
        val layout = TolbaPrintDocumentAdapter(File(tmp.root, "missing.docx")).previewLayout()
        assertFalse(layout.ok)
        assertEquals(0, layout.pageCount)
        assertTrue(layout.pages.isEmpty())
        // 50.85's ninth site: the reason is the extractor's code now, not an Arabic sentence, so a
        // screen can word it. The sentence that used to be here is on the log line beside it.
        assertEquals(ExtractFailureCodes.SOURCE_UNREADABLE, layout.reason)
    }

    @Test
    fun `an image is not a text route`() {
        val layout = TolbaPrintDocumentAdapter(fileOf("pic.png", byteArrayOf(1, 2, 3))).previewLayout()
        assertEquals(TolbaPrintDocumentAdapter.PreviewLayout.failed(TolbaPrintDocumentAdapter.PreviewLayout.NOT_A_TEXT_ROUTE), layout)
    }

    @Test
    fun `thumbnail size keeps the page shape and render checks the page number`() {
        // 400 * 842 / 595 = 566.05, and the integer division truncates, so A4 at 400 wide is 566 tall.
        assertEquals(400 to 566, TextPagePreview.sizeFor(595, 842, 400))
        val file = fileOf("two.txt", (1..80).joinToString("\n") { "x$it" }.toByteArray())
        val layout = TolbaPrintDocumentAdapter(file).previewLayout()
        val bitmap = TextPagePreview.render(layout, 1, 400)
        assertEquals(400, bitmap.width)
        // The render allocates through the same sizeFor arithmetic, so the bitmap is 566 tall too:
        // 400 * 842 / 595 = 566.05, truncated. 565 was the old value here as well.
        assertEquals(566, bitmap.height)
        for (bad in listOf(0, layout.pageCount + 1)) {
            try {
                TextPagePreview.render(layout, bad, 400)
                fail("page $bad is outside the layout")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message!!.contains("outside"))
            }
        }
    }
}
