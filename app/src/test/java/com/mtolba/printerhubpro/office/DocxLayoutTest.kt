package com.mtolba.printerhubpro.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three decisions the layout owns, pinned separately because they fail differently.
 *
 * The metrics are a fixed six points per character and 1.4 times the size for a line, so every
 * number below is arithmetic rather than a tolerance: a wrapping bug shows as a wrong line count,
 * not as a rendering difference nobody can see in a test.
 */
class DocxLayoutTest {

    private object Fixed : TextMetrics {
        override fun widthPt(text: String, sizePt: Float, bold: Boolean): Float = 6f * text.length
        override fun lineHeightPt(sizePt: Float): Float = 1.4f * sizePt
    }

    private val a4 = PageGeometry(595f, 842f, 72f, 72f, 72f, 72f)

    private fun run(text: String, size: Float = 11f, bold: Boolean = false) =
        DocxRun(text, bold, false, size)

    private fun paragraph(text: String, breakBefore: Boolean = false, align: DocxAlign = DocxAlign.START) =
        DocxBlock.Paragraph(listOf(run(text)), align, breakBefore)

    private fun document(vararg blocks: DocxBlock, notes: List<DocxNote> = emptyList()) =
        DocxDocument(a4, blocks.toList(), notes)

    @Test
    fun `Arabic wraps on whitespace and never inside a word`() {
        val words = (1..60).map { "كلمة$it" }
        val text = words.joinToString(" ")
        val plan = DocxLayout.plan(document(paragraph(text)), Fixed)

        val lines = plan.lines()
        assertTrue("the paragraph did not wrap at all", lines.size > 1)
        for (line in lines) {
            assertTrue(
                "a line is wider than the text column: ${line.widthPt}",
                line.widthPt <= a4.textWidthPt
            )
        }
        // Joining the lines back with single spaces must reproduce the source exactly. A wrap that
        // cut a word would still fit the width, and this is what catches it.
        assertEquals(text, lines.joinToString(" ") { it.text })
        for (line in lines) {
            for (piece in line.text.split(' ')) {
                assertTrue("a word was cut: $piece", words.contains(piece))
            }
        }
    }

    @Test
    fun `an explicit page break starts a page even when the first one is not full`() {
        val plan = DocxLayout.plan(
            document(paragraph("PAGE ONE"), paragraph("PAGE TWO", breakBefore = true)),
            Fixed
        )
        assertEquals(2, plan.pages.size)
        assertEquals("PAGE ONE", plan.pages[0].lines.single().text)
        assertEquals("PAGE TWO", plan.pages[1].lines.single().text)
        // The break is not the wrap: page one holds one short line and has room for hundreds more.
        assertEquals(72f, plan.pages[1].lines.single().yPt, 0.01f)
    }

    @Test
    fun `a table header row comes back at the top of the next page`() {
        val header = DocxRow(listOf(cell("HEADER")), header = true)
        val rows = (1..40).map { DocxRow(listOf(cell("row$it")), header = false) }
        val table = DocxBlock.Table(listOf(header) + rows, listOf(451f), 1)

        val plan = DocxLayout.plan(document(table), Fixed)

        assertTrue("the table did not run onto a second page", plan.pages.size >= 2)
        val second = plan.pages[1]
        assertEquals("HEADER", second.lines.first().text)
        assertTrue("the first frame on page two is not a header", second.frames.first().header)
        // The row starts at the top margin; its text sits two points in, inside the cell.
        assertEquals(72f, second.frames.first().yPt, 0.01f)
        assertEquals(74f, second.lines.first().yPt, 0.01f)
        // And the body carries on rather than restarting.
        assertTrue(second.lines.drop(1).isNotEmpty())
        assertFalse(second.lines.drop(1).any { it.text == "HEADER" })
    }

    @Test
    fun `column frames sit on the declared widths`() {
        val row = DocxRow(listOf(cell("a"), cell("b"), cell("c")), header = false)
        val table = DocxBlock.Table(listOf(row), listOf(100f, 200f, 100f), 0)

        val plan = DocxLayout.plan(document(table), Fixed)
        val frames = plan.pages[0].frames

        assertEquals(3, frames.size)
        assertEquals(72f, frames[0].xPt, 0.01f)
        assertEquals(100f, frames[0].widthPt, 0.01f)
        assertEquals(172f, frames[1].xPt, 0.01f)
        assertEquals(200f, frames[1].widthPt, 0.01f)
        assertEquals(372f, frames[2].xPt, 0.01f)
    }

    @Test
    fun `a cell spanning two columns is one frame of both widths`() {
        val wide = DocxCell(listOf(paragraph("wide")), colSpan = 2, merge = DocxMerge.NONE)
        val tail = DocxCell(listOf(paragraph("tail")), colSpan = 1, merge = DocxMerge.NONE)
        val table = DocxBlock.Table(listOf(DocxRow(listOf(wide, tail), header = false)), listOf(100f, 200f, 100f), 0)

        val frames = DocxLayout.plan(document(table), Fixed).pages[0].frames

        assertEquals(2, frames.size)
        assertEquals(300f, frames[0].widthPt, 0.01f)
        assertEquals(372f, frames[1].xPt, 0.01f)
    }

    @Test
    fun `a continued vertical merge draws no second box`() {
        val restart = DocxCell(listOf(paragraph("top")), colSpan = 1, merge = DocxMerge.RESTART)
        val continued = DocxCell(emptyList(), colSpan = 1, merge = DocxMerge.CONTINUE)
        val side = DocxCell(listOf(paragraph("side")), colSpan = 1, merge = DocxMerge.NONE)
        val table = DocxBlock.Table(
            listOf(
                DocxRow(listOf(restart, side), header = false),
                DocxRow(listOf(continued, side), header = false)
            ),
            listOf(200f, 200f),
            0
        )

        val frames = DocxLayout.plan(document(table), Fixed).pages[0].frames

        // Two rows of two columns is four boxes, and the merged column is drawn once, so three:
        // one tall box would be a merge this slice cannot draw, and it says so instead.
        assertEquals(3, frames.size)
        assertEquals(1, frames.count { it.xPt == 72f })
    }

    @Test
    fun `a line keeps each run's own style instead of flattening it`() {
        val mixed = DocxBlock.Paragraph(
            listOf(
                DocxRun("regular", bold = false, italic = false, sizePt = 11f),
                DocxRun(" BOLD", bold = true, italic = false, sizePt = 11f),
                DocxRun(" كبير", bold = false, italic = false, sizePt = 14f)
            ),
            DocxAlign.START,
            false
        )

        val line = DocxLayout.plan(document(mixed), Fixed).lines().single()

        assertEquals("regular BOLD كبير", line.text)
        assertEquals(3, line.spans.size)
        assertEquals(listOf(false, true, false), line.spans.map { it.bold })
        assertEquals(listOf(11f, 11f, 14f), line.spans.map { it.sizePt })
        assertEquals(" BOLD", line.spans[1].text)
        assertEquals(14f, line.sizePt, 0.01f)
        assertTrue(line.bold)
    }

    @Test
    fun `a change of style never inserts spaces or permits a wrap inside a word`() {
        val split = DocxBlock.Paragraph(
            listOf(run("note"), run("book", bold = true), run("  دفتر"), run("كم", bold = true)),
            DocxAlign.START,
            false
        )
        val line = DocxLayout.plan(document(split), Fixed).lines().single()
        assertEquals("notebook  دفتركم", line.text)
        assertEquals(listOf(false, true, false, true), line.spans.map { it.bold })
        val narrow = DocxDocument(a4.copy(widthPt = a4.marginLeftPt + a4.marginRightPt + 30f), listOf(split), emptyList())
        val wrapped = DocxLayout.plan(narrow, Fixed).lines()
        assertEquals(listOf("notebook", "دفتركم"), wrapped.map { it.text })
    }

    @Test
    fun `explicit leading trailing and repeated spaces keep their style across a hard break`() {
        val split = DocxBlock.Paragraph(
            listOf(run("  A "), run(" \n  B  ", bold = true)), DocxAlign.START, false
        )
        val plan = DocxLayout.plan(document(split), Fixed)
        assertEquals(listOf("  A  ", "  B  "), plan.lines().map { it.text })
        assertEquals(listOf("  A ", " "), plan.lines().first().spans.map { it.text })
        assertEquals(listOf(false, true), plan.lines().first().spans.map { it.bold })
    }

    @Test
    fun `justified text is laid out flush start and says so`() {
        val plan = DocxLayout.plan(document(paragraph("some words here", align = DocxAlign.JUSTIFY)), Fixed)

        assertEquals(72f, plan.lines().first().xPt, 0.01f)
        assertTrue(plan.notes.any { it.code == DocxNote.ALIGN_JUSTIFY_AS_START })
    }

    @Test
    fun `the reader's notes reach the plan`() {
        val note = DocxNote(DocxNote.IMAGE_NOT_DRAWN, "1")
        val plan = DocxLayout.plan(document(paragraph("text"), notes = listOf(note)), Fixed)
        assertTrue(plan.notes.contains(note))
    }

    private fun cell(text: String): DocxCell =
        DocxCell(listOf(paragraph(text)), colSpan = 1, merge = DocxMerge.NONE)
}
