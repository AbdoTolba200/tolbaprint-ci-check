package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Spec §8.30/§8.31/§8.37: the text of a spreadsheet, a slide deck, an OpenDocument file, an RTF, an
 * HTML page, an EPUB and an archive is readable, so none of them is refused.
 */
class DocumentTextExtractorTest {

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { stream ->
            entries.forEach { (name, content) ->
                stream.putNextEntry(ZipEntry(name))
                stream.write(content.toByteArray(Charsets.UTF_8))
                stream.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun xlsx(): ByteArray = zip(
        "xl/workbook.xml" to """<workbook><sheets><sheet name="الطلاب" sheetId="1"/></sheets></workbook>""",
        "xl/sharedStrings.xml" to """<sst><si><t>الاسم</t></si><si><t>العمر</t></si><si><t>علي</t></si></sst>""",
        "xl/worksheets/sheet1.xml" to
            """<worksheet><sheetData>
               <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
               <row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>30</v></c></row>
               </sheetData></worksheet>"""
    )

    private fun pptx(): ByteArray = zip(
        "ppt/slides/slide2.xml" to """<p:sld><a:t>الشريحة الثانية</a:t></p:sld>""",
        "ppt/slides/slide1.xml" to """<p:sld><a:t>العنوان</a:t><a:t>سطر ثان</a:t></p:sld>"""
    )

    @Test
    fun `a spreadsheet becomes one line per row with a sheet header`() {
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.SHEET, xlsx())
        assertTrue(result.ok)
        assertTrue(result.text.startsWith("الطلاب"))
        assertTrue(result.text.contains("الاسم\tالعمر"))
        assertTrue(result.text.contains("علي\t30"))
        assertEquals(2, result.blocks)
        assertTrue(result.note.isNotBlank())
    }

    @Test
    fun `slides are printed in slide order with a blank line between them`() {
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.SLIDES, pptx())
        assertTrue(result.ok)
        assertTrue(result.text.indexOf("العنوان") < result.text.indexOf("الشريحة الثانية"))
        assertTrue(result.text.contains("سطر ثان"))
        assertEquals(2, result.blocks)
    }

    @Test
    fun `an opendocument file is read from content xml`() {
        val bytes = zip(
            "content.xml" to """<office:document-content><text:p>الفقرة الأولى</text:p><text:p>الفقرة الثانية</text:p></office:document-content>"""
        )
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.OPEN_DOCUMENT, bytes)
        assertTrue(result.ok)
        assertEquals("الفقرة الأولى\nالفقرة الثانية", result.text)
        assertEquals(2, result.blocks)
    }

    @Test
    fun `rtf control words become text and paragraph breaks`() {
        val bytes = "{\\rtf1\\ansi\\deff0 Hello \\b bold\\b0 \\par Second line}".toByteArray(Charsets.ISO_8859_1)
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.RTF, bytes)
        assertTrue(result.ok)
        assertTrue(result.text.contains("Hello"))
        assertTrue(result.text.contains("bold"))
        assertTrue(result.text.contains("Second line"))
        assertTrue(result.text.contains("\n"))
    }

    @Test
    fun `html loses scripts and keeps paragraph text`() {
        val bytes = ("<html><head><style>p{color:red}</style><script>var a=1;</script></head>" +
            "<body><p>أول فقرة</p><p>ثاني فقرة</p></body></html>").toByteArray(Charsets.UTF_8)
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.HTML, bytes)
        assertTrue(result.ok)
        assertTrue(result.text.contains("أول فقرة"))
        assertTrue(result.text.contains("ثاني فقرة"))
        assertFalse(result.text.contains("color:red"))
        assertFalse(result.text.contains("var a"))
    }

    @Test
    fun `an archive prints its entry names and says the contents are not printed`() {
        val bytes = zip("report.pdf" to "x", "photos/a.jpg" to "y")
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.ARCHIVE, bytes)
        assertTrue(result.ok)
        assertTrue(result.text.contains("report.pdf"))
        assertTrue(result.text.contains("photos/a.jpg"))
        assertEquals(2, result.blocks)
        assertTrue(result.note.contains("قائمة"))
    }

    @Test
    fun `plain text keeps its arabic characters`() {
        val bytes = "سطر أول\nسطر ثان".toByteArray(Charsets.UTF_8)
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.TEXT, bytes)
        assertTrue(result.ok)
        assertEquals("سطر أول\nسطر ثان", result.text)
    }

    @Test
    fun `unknown bytes print their readable runs and say so`() {
        val bytes = ByteArray(16) + "PRINTER READY".toByteArray(Charsets.US_ASCII) + ByteArray(8)
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.UNKNOWN, bytes)
        assertTrue(result.ok)
        assertTrue(result.text.contains("PRINTER READY"))
        assertTrue(result.note.contains("لم يُتعرَّف"))
    }

    @Test
    fun `an svg prints its labels`() {
        val bytes = """<svg><title>شعار</title><text x="1">اسم الشركة</text></svg>""".toByteArray(Charsets.UTF_8)
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.SVG_IMAGE, bytes)
        assertTrue(result.ok)
        assertTrue(result.text.contains("اسم الشركة"))
        assertTrue(result.text.contains("شعار"))
    }

    @Test
    fun `an empty file is refused with a reason instead of printing a blank page`() {
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.TEXT, ByteArray(0))
        assertFalse(result.ok)
        assertTrue(result.reason.isNotBlank())
    }

    @Test
    fun `an epub is read chapter by chapter`() {
        val bytes = zip(
            "OEBPS/ch1.xhtml" to "<html><body><p>الفصل الأول</p></body></html>",
            "OEBPS/ch2.xhtml" to "<html><body><p>الفصل الثاني</p></body></html>"
        )
        val result = DocumentTextExtractor.extract(DocumentTypeRouter.Kind.EPUB, bytes)
        assertTrue(result.ok)
        assertTrue(result.text.contains("الفصل الأول"))
        assertTrue(result.text.contains("الفصل الثاني"))
        assertEquals(2, result.blocks)
    }
}
