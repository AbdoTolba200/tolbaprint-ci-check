package com.mtolba.printerhubpro.office

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The workbook reader, against a workbook built here as a real package.
 *
 * The column widths pinned below were converted independently, before this code existed:
 * 10 characters is 75 pixels and 56.25 points, 20 characters is 145 pixels and 108.75 points, at
 * 7 pixels per character plus the 5 pixel padding, and 72/96 to points.
 */
class XlsxReaderTest {

    private fun workbook(sheet: String = sheetXml()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun part(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            part(
                "xl/workbook.xml",
                """<?xml version="1.0"?><workbook xmlns:r="r"><sheets>
                   <sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>"""
            )
            part(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0"?><Relationships>
                   <Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/>
                   </Relationships>"""
            )
            part(
                "xl/sharedStrings.xml",
                """<?xml version="1.0"?><sst>
                   <si><t>Hello</t></si>
                   <si><r><t>Ri</t></r><r><t>ch</t></r></si></sst>"""
            )
            part(
                "xl/styles.xml",
                """<?xml version="1.0"?><styleSheet>
                   <numFmts><numFmt numFmtId="164" formatCode="yyyy-mm-dd"/></numFmts>
                   <fonts><font/><font><b/></font></fonts>
                   <cellXfs><xf numFmtId="0" fontId="0"/><xf numFmtId="0" fontId="1"/>
                     <xf numFmtId="164" fontId="0"/><xf numFmtId="9" fontId="0"/></cellXfs>
                   </styleSheet>"""
            )
            part("xl/worksheets/sheet1.xml", sheet)
        }
        return out.toByteArray()
    }

    private fun sheetXml(): String =
        """<?xml version="1.0"?><worksheet>
           <cols><col min="1" max="1" width="10"/><col min="2" max="2" width="20"/></cols>
           <sheetData>
             <row r="1" ht="30">
               <c r="A1" s="1" t="inlineStr"><is><t>HEADER</t></is></c>
               <c r="B1" t="s"><v>0</v></c>
             </row>
             <row r="2">
               <c r="A2" s="2"><v>46063</v></c>
               <c r="B2" s="3"><v>0.256</v></c>
             </row>
             <row r="3">
               <c r="A3" t="b"><v>1</v></c>
               <c r="B3" t="e"><v>#DIV/0!</v></c>
             </row>
             <row r="4">
               <c r="A4"><f>SUM(A2:A3)</f></c>
               <c r="B4" t="str"><f>A2&amp;B2</f><v>joined</v></c>
             </row>
           </sheetData>
           <mergeCells><mergeCell ref="A5:B5"/></mergeCells>
           <pageSetup paperSize="9" orientation="landscape"/>
           </worksheet>"""

    private fun ok(bytes: ByteArray = workbook()): XlsxWorkbook {
        val read = XlsxReader.read(bytes)
        assertTrue("expected a workbook, got $read", read is XlsxRead.Ok)
        return (read as XlsxRead.Ok).workbook
    }

    private fun cell(book: XlsxWorkbook, row: Int, column: Int): XlsxCell? =
        book.sheets[0].rows.first { it.index == row }.cells.firstOrNull { it.column == column }

    @Test
    fun `declared column widths arrive in points`() {
        val sheet = ok().sheets[0]
        assertEquals(2, sheet.columns.size)
        assertEquals(56.25f, sheet.columns[0].widthPt, 0.01f)
        assertEquals(108.75f, sheet.columns[1].widthPt, 0.01f)
    }

    @Test
    fun `shared, inline and rich strings are read as text`() {
        val book = ok()
        assertEquals("HEADER", cell(book, 0, 0)?.text)
        assertEquals("Hello", cell(book, 0, 1)?.text)
        // The second shared string is two runs; its text is kept and the loss of the runs is noted.
        val rich = ok(
            workbook(
                sheetXml().replace(
                    "<c r=\"B1\" t=\"s\"><v>0</v></c>",
                    "<c r=\"B1\" t=\"s\"><v>1</v></c>"
                )
            )
        )
        assertEquals("Rich", cell(rich, 0, 1)?.text)
        assertTrue(rich.notes.any { it.code == XlsxNote.RICH_TEXT_FLATTENED })
    }

    @Test
    fun `a date and a percentage carry their own formatting`() {
        val book = ok()
        assertEquals("2026-02-10", cell(book, 1, 0)?.text)
        assertEquals(XlsxAlign.END, cell(book, 1, 0)?.align)
        assertEquals("26%", cell(book, 1, 1)?.text)
    }

    @Test
    fun `a boolean and an error are shown as what they are`() {
        val book = ok()
        assertEquals("TRUE", cell(book, 2, 0)?.text)
        assertEquals(XlsxAlign.CENTER, cell(book, 2, 0)?.align)
        assertEquals("#DIV/0!", cell(book, 2, 1)?.text)
        assertTrue(book.notes.any { it.code == XlsxNote.ERROR_VALUE_SHOWN })
    }

    @Test
    fun `a formula with no cached result is shown as the formula, never as a number`() {
        val book = ok()
        val formulaCell = cell(book, 3, 0)
        assertEquals("=SUM(A2:A3)", formulaCell?.text)
        assertTrue(book.notes.any { it.code == XlsxNote.FORMULA_WITHOUT_CACHED_VALUE })
        // And a formula that does carry its cached text result shows that result.
        assertEquals("joined", cell(book, 3, 1)?.text)
    }

    @Test
    fun `bold comes from the cell's style, not from a guess`() {
        val book = ok()
        assertEquals(true, cell(book, 0, 0)?.bold)
        assertEquals(false, cell(book, 1, 0)?.bold)
    }

    @Test
    fun `merged ranges, page setup and row heights are read`() {
        val sheet = ok().sheets[0]
        assertEquals(1, sheet.merges.size)
        assertEquals(XlsxMerge(4, 0, 4, 1), sheet.merges[0])
        assertTrue(sheet.setup.landscape)
        assertEquals(842f, sheet.setup.pageForPrint.widthPt, 0.01f)
        assertEquals(30f, sheet.rows.first().heightPt, 0.01f)
    }

    @Test
    fun `a package with no workbook part is refused with its own code`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("xl/styles.xml"))
            zip.write("<styleSheet/>".toByteArray())
            zip.closeEntry()
        }
        val read = XlsxReader.read(out.toByteArray())
        assertTrue(read is XlsxRead.Refused)
        assertEquals(XlsxRefusal.NO_WORKBOOK_PART, (read as XlsxRead.Refused).refusal.code)
    }

    @Test
    fun `a sheet that breaks after a valid row is refused, not printed shorter`() {
        val read = XlsxReader.read(
            workbook(
                """<?xml version="1.0"?><worksheet><sheetData>
                   <row r="1"><c r="A1" t="inlineStr"><is><t>first</t></is></c></row>
                   <row r="2"><c r="A2" t="inlineStr"><is><t>cut"""
            )
        )
        assertTrue("expected a refusal, got $read", read is XlsxRead.Refused)
        assertEquals(XlsxRefusal.MALFORMED, (read as XlsxRead.Refused).refusal.code)
    }

    @Test
    fun `an empty sheet is refused rather than printed blank`() {
        val read = XlsxReader.read(
            workbook("""<?xml version="1.0"?><worksheet><sheetData/></worksheet>""")
        )
        assertTrue(read is XlsxRead.Refused)
        assertEquals(XlsxRefusal.NO_CELL_TEXT, (read as XlsxRead.Refused).refusal.code)
    }
}
