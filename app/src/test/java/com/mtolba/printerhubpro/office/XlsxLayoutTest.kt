package com.mtolba.printerhubpro.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where a sheet's columns and rows land on the page, and the two boxes that are easy to get wrong:
 * a merged range and a row that does not fit.
 */
class XlsxLayoutTest {

    private object Fixed : TextMetrics {
        override fun widthPt(text: String, sizePt: Float, bold: Boolean): Float = 6f * text.length
        override fun lineHeightPt(sizePt: Float): Float = 1.4f * sizePt
    }

    private val a4 = PageGeometry(595f, 842f, 72f, 72f, 72f, 72f)

    private fun cell(column: Int, text: String, align: XlsxAlign = XlsxAlign.START) =
        XlsxCell(column, text, align, false, false)

    private fun sheet(
        columns: List<XlsxColumn>,
        rows: List<XlsxRow>,
        merges: List<XlsxMerge> = emptyList()
    ) = XlsxSheet("Sheet1", columns, rows, merges, SheetSetup(a4, landscape = false, fitToWidth = false))

    @Test
    fun `columns start where their declared widths put them`() {
        val book = XlsxWorkbook(
            listOf(
                sheet(
                    listOf(XlsxColumn(0, 56.25f), XlsxColumn(1, 108.75f)),
                    listOf(XlsxRow(0, 15f, listOf(cell(0, "a"), cell(1, "b"))))
                )
            ),
            emptyList()
        )

        val frames = XlsxLayout.plan(book, Fixed).pages[0].frames

        assertEquals(2, frames.size)
        assertEquals(72f, frames[0].xPt, 0.01f)
        assertEquals(56.25f, frames[0].widthPt, 0.01f)
        assertEquals(128.25f, frames[1].xPt, 0.01f)
        assertEquals(108.75f, frames[1].widthPt, 0.01f)
    }

    @Test
    fun `a number sits at the end of its cell and text at the start`() {
        val book = XlsxWorkbook(
            listOf(
                sheet(
                    listOf(XlsxColumn(0, 56.25f), XlsxColumn(1, 108.75f)),
                    listOf(XlsxRow(0, 15f, listOf(cell(0, "text"), cell(1, "1234", XlsxAlign.END))))
                )
            ),
            emptyList()
        )

        val lines = XlsxLayout.plan(book, Fixed).lines()

        assertEquals(74f, lines[0].xPt, 0.01f)
        // 128.25 + 108.75 - 2 padding - 24 of text (four characters at six points).
        assertEquals(211f, lines[1].xPt, 0.01f)
    }

    @Test
    fun `a merged range is one box, not the boxes under it`() {
        val book = XlsxWorkbook(
            listOf(
                sheet(
                    listOf(XlsxColumn(0, 56.25f), XlsxColumn(1, 108.75f)),
                    listOf(
                        XlsxRow(0, 15f, listOf(cell(0, "wide"), cell(1, "covered"))),
                        XlsxRow(1, 15f, listOf(cell(0, "x"), cell(1, "y")))
                    ),
                    listOf(XlsxMerge(0, 0, 0, 1))
                )
            ),
            emptyList()
        )

        val page = XlsxLayout.plan(book, Fixed).pages[0]

        // The merged box spans both columns, and the covered cell draws no second box of its own.
        assertEquals(3, page.frames.size)
        assertEquals(165f, page.frames[0].widthPt, 0.01f)
        assertTrue(page.lines.none { it.text == "covered" })
    }

    @Test
    fun `a row that does not fit starts a new page`() {
        val rows = (1..80).map { XlsxRow(it, 15f, listOf(cell(0, "row$it"))) }
        val book = XlsxWorkbook(listOf(sheet(listOf(XlsxColumn(0, 56.25f)), rows)), emptyList())

        val plan = XlsxLayout.plan(book, Fixed)

        assertTrue("the sheet did not run onto a second page", plan.pages.size >= 2)
        assertEquals("row1", plan.pages[0].lines.first().text)
        assertTrue(plan.pages[1].lines.isNotEmpty())
        assertEquals(72f, plan.pages[1].frames.first().yPt, 0.01f)
    }

    @Test
    fun `text wider than its column is reported, not silently clipped`() {
        val long = "this text is much wider than the column"
        val book = XlsxWorkbook(
            listOf(sheet(listOf(XlsxColumn(0, 56.25f)), listOf(XlsxRow(0, 15f, listOf(cell(0, long)))))),
            emptyList()
        )

        val plan = XlsxLayout.plan(book, Fixed)

        assertTrue(plan.notes.any { it.code == XlsxNote.CELL_TEXT_CLIPPED })
    }

    @Test
    fun `the workbook's own notes reach the plan`() {
        val note = XlsxNote(XlsxNote.NUMBER_FORMAT_NOT_SUPPORTED, "0.0E+00")
        val book = XlsxWorkbook(
            listOf(sheet(listOf(XlsxColumn(0, 56.25f)), listOf(XlsxRow(0, 15f, listOf(cell(0, "x")))))),
            listOf(note)
        )
        assertTrue(XlsxLayout.plan(book, Fixed).notes.contains(note))
    }
}
