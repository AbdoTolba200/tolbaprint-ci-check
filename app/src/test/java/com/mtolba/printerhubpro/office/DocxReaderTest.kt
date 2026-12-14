package com.mtolba.printerhubpro.office

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the reader can be held to, on a plain JVM.
 *
 * The fixtures are built here as real zip packages, so nothing about the reader is proved against
 * a mock of itself: the bytes go in as a .docx goes in.
 */
class DocxReaderTest {

    private fun packageOf(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun document(body: String): ByteArray = packageOf(
        "word/document.xml" to
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
            <w:body>$body</w:body></w:document>"""
    )

    private fun ok(bytes: ByteArray): DocxDocument {
        val read = DocxReader.read(bytes)
        assertTrue("expected a document, got $read", read is DocxRead.Ok)
        return (read as DocxRead.Ok).document
    }

    @Test
    fun `the page comes from sectPr in points, not from a default`() {
        val doc = ok(
            document(
                """<w:p><w:r><w:t>text</w:t></w:r></w:p>
                   <w:sectPr><w:pgSz w:w="11906" w:h="16838"/>
                   <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/></w:sectPr>"""
            )
        )
        assertEquals(595.3f, doc.page.widthPt, 0.1f)
        assertEquals(841.9f, doc.page.heightPt, 0.1f)
        assertEquals(72f, doc.page.marginLeftPt, 0.01f)
        assertEquals(72f, doc.page.marginBottomPt, 0.01f)
        // 11906 twips across, 1440 twips of margin each side: 451.3 points of text.
        assertEquals(451.3f, doc.page.textWidthPt, 0.1f)
    }

    @Test
    fun `bold, italic and a half-point size arrive as points`() {
        val doc = ok(
            document(
                """<w:p><w:r><w:rPr><w:b/><w:i/><w:sz w:val="24"/></w:rPr><w:t>BOLD</w:t></w:r>
                   <w:r><w:t>PLAIN</w:t></w:r></w:p>"""
            )
        )
        val paragraph = doc.blocks.single() as DocxBlock.Paragraph
        assertEquals(2, paragraph.runs.size)
        assertEquals("BOLD", paragraph.runs[0].text)
        assertTrue(paragraph.runs[0].bold)
        assertTrue(paragraph.runs[0].italic)
        assertEquals(12f, paragraph.runs[0].sizePt, 0.01f)
        assertEquals("PLAIN", paragraph.runs[1].text)
        assertTrue(!paragraph.runs[1].bold)
        assertEquals(11f, paragraph.runs[1].sizePt, 0.01f)
    }

    @Test
    fun `a table keeps its declared column widths in points`() {
        val doc = ok(
            document(
                """<w:tbl><w:tblGrid><w:gridCol w:w="2000"/><w:gridCol w:w="4000"/></w:tblGrid>
                   <w:tr><w:trPr><w:tblHeader/></w:trPr>
                     <w:tc><w:p><w:r><w:t>H1</w:t></w:r></w:p></w:tc>
                     <w:tc><w:p><w:r><w:t>H2</w:t></w:r></w:p></w:tc></w:tr>
                   <w:tr><w:tc><w:p><w:r><w:t>a</w:t></w:r></w:p></w:tc>
                     <w:tc><w:p><w:r><w:t>b</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"""
            )
        )
        val table = doc.blocks.single() as DocxBlock.Table
        assertEquals(listOf(100f, 200f), table.gridPt)
        assertEquals(1, table.headerRows)
        assertTrue(table.rows[0].header)
        assertTrue(!table.rows[1].header)
        assertEquals(2, table.rows.size)
    }

    @Test
    fun `a merged cell says how many columns it spans and which half it is`() {
        val doc = ok(
            document(
                """<w:tbl><w:tblGrid><w:gridCol w:w="2000"/><w:gridCol w:w="2000"/></w:tblGrid>
                   <w:tr><w:tc><w:tcPr><w:gridSpan w:val="2"/></w:tcPr>
                     <w:p><w:r><w:t>wide</w:t></w:r></w:p></w:tc></w:tr>
                   <w:tr><w:tc><w:tcPr><w:vMerge w:val="restart"/></w:tcPr>
                     <w:p><w:r><w:t>top</w:t></w:r></w:p></w:tc>
                     <w:tc><w:p><w:r><w:t>side</w:t></w:r></w:p></w:tc></w:tr>
                   <w:tr><w:tc><w:tcPr><w:vMerge/></w:tcPr><w:p/></w:tc>
                     <w:tc><w:p><w:r><w:t>side2</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"""
            )
        )
        val table = doc.blocks.single() as DocxBlock.Table
        assertEquals(2, table.rows[0].cells[0].colSpan)
        assertEquals(DocxMerge.RESTART, table.rows[1].cells[0].merge)
        assertEquals(DocxMerge.CONTINUE, table.rows[2].cells[0].merge)
        // The layout cannot span a cell's height across rows yet, and it says so rather than
        // drawing a box that looks merged and is not.
        assertTrue(doc.notes.any { it.code == DocxNote.VERTICAL_MERGE_HEIGHT_NOT_SPANNED })
    }

    @Test
    fun `formatting this slice does not render is reported, not silently dropped`() {
        val doc = ok(
            document(
                """<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                   <w:r><w:rPr><w:u w:val="single"/></w:rPr><w:t>underlined</w:t></w:r>
                   <w:r><w:drawing/></w:r></w:p>"""
            )
        )
        val codes = doc.notes.map { it.code }.toSet()
        assertTrue("style: $codes", codes.contains(DocxNote.STYLE_NOT_RESOLVED))
        assertTrue("run formatting: $codes", codes.contains(DocxNote.RUN_FORMATTING_NOT_RENDERED))
        assertTrue("image: $codes", codes.contains(DocxNote.IMAGE_NOT_DRAWN))
    }

    @Test
    fun `a page break inside a paragraph splits it and starts the next page`() {
        val doc = ok(
            document(
                """<w:p><w:r><w:t>PAGE ONE</w:t></w:r><w:r><w:br w:type="page"/></w:r>
                   <w:r><w:t>PAGE TWO</w:t></w:r></w:p>"""
            )
        )
        assertEquals(2, doc.blocks.size)
        assertEquals("PAGE ONE", ((doc.blocks[0] as DocxBlock.Paragraph).runs[0]).text)
        val second = doc.blocks[1] as DocxBlock.Paragraph
        assertTrue(second.breakBefore)
        assertEquals("PAGE TWO", second.runs[0].text)
    }

    @Test
    fun `an Arabic run keeps its text and its complex-script size`() {
        val doc = ok(
            document(
                """<w:p><w:r><w:rPr><w:szCs w:val="28"/></w:rPr>
                   <w:t>محضر الاجتماع رقم ٤</w:t></w:r></w:p>"""
            )
        )
        val paragraph = doc.blocks.single() as DocxBlock.Paragraph
        assertEquals("محضر الاجتماع رقم ٤", paragraph.runs[0].text)
        assertEquals(14f, paragraph.runs[0].sizePt, 0.01f)
    }

    @Test
    fun `a file that is not a package is refused with its own code`() {
        val read = DocxReader.read("not a zip at all".toByteArray())
        assertTrue(read is DocxRead.Refused)
        assertEquals(DocxRefusal.NOT_A_PACKAGE, (read as DocxRead.Refused).refusal.code)
    }

    @Test
    fun `a package with no document part is refused, not read as empty`() {
        val read = DocxReader.read(packageOf("word/styles.xml" to "<styles/>"))
        assertTrue(read is DocxRead.Refused)
        assertEquals(DocxRefusal.NO_DOCUMENT_PART, (read as DocxRead.Refused).refusal.code)
    }

    @Test
    fun `a document with no renderable text is refused rather than printed blank`() {
        val read = DocxReader.read(document("<w:p/>"))
        assertTrue(read is DocxRead.Refused)
        assertEquals(DocxRefusal.NO_READABLE_TEXT, (read as DocxRead.Refused).refusal.code)
    }

    @Test
    fun `a document that breaks after a valid paragraph is refused, not printed shorter`() {
        val read = DocxReader.read(
            document("<w:p><w:r><w:t>first paragraph</w:t></w:r></w:p><w:p><w:r><w:t>cut off")
        )
        assertTrue("expected a refusal, got $read", read is DocxRead.Refused)
        assertEquals(DocxRefusal.MALFORMED, (read as DocxRead.Refused).refusal.code)
    }

    @Test
    fun `a document closed by the wrong tag is refused`() {
        val read = DocxReader.read(
            document("<w:p><w:r><w:t>text</w:t></w:r></w:q>")
        )
        assertTrue("expected a refusal, got $read", read is DocxRead.Refused)
        assertEquals(DocxRefusal.MALFORMED, (read as DocxRead.Refused).refusal.code)
    }

    @Test
    fun `a package with more parts than any document needs is refused before it is expanded`() {
        val parts = (1..(OfficePackage.MAX_ENTRIES + 5)).map { "word/part$it.xml" to "<x/>" }
        val read = DocxReader.read(packageOf(*parts.toTypedArray()))
        assertTrue(read is DocxRead.Refused)
        val detail = (read as DocxRead.Refused).refusal.detail
        assertTrue(detail, detail.contains("PACKAGE_TOO_MANY_PARTS"))
    }
}
