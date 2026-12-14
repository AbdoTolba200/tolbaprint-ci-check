package com.mtolba.printerhubpro.office

/**
 * Lays each sheet onto pages.
 *
 * The decisions here mirror the DOCX side and are pinned the same way: a column starts where the
 * declared width says it does, a row that does not fit starts a new page, and a merged range is one
 * box rather than the boxes under it. A sheet's own page setup decides the paper; a fit-to-width
 * request is reported rather than half-applied, because scaling that is not computed is a printout
 * that silently differs from the sheet.
 */
object XlsxLayout {

    private const val CELL_PADDING_PT = 2f

    fun plan(workbook: XlsxWorkbook, metrics: TextMetrics): XlsxPagePlan {
        val notes = workbook.notes.toMutableList()
        val pages = mutableListOf<PlannedPage>()
        for (sheet in workbook.sheets) {
            pages.addAll(layOutSheet(sheet, metrics, notes))
        }
        return XlsxPagePlan(pages, notes)
    }

    private fun layOutSheet(
        sheet: XlsxSheet,
        metrics: TextMetrics,
        notes: MutableList<XlsxNote>
    ): List<PlannedPage> {
        val page = sheet.setup.pageForPrint
        val left = page.marginLeftPt
        val bottom = page.heightPt - page.marginBottomPt

        val widths = sheet.columns.associate { it.index to it.widthPt }
        val columnX = LinkedHashMap<Int, Float>()
        var running = left
        for (column in sheet.columns.sortedBy { it.index }) {
            columnX[column.index] = running
            running += column.widthPt
        }

        val rowHeights = sheet.rows.associate { it.index to it.heightPt }
        val mergeByAnchor = sheet.merges.associateBy { it.firstRow to it.firstColumn }
        val covered = HashSet<Pair<Int, Int>>()
        for (merge in sheet.merges) {
            for (row in merge.firstRow..merge.lastRow) {
                for (column in merge.firstColumn..merge.lastColumn) {
                    if (row != merge.firstRow || column != merge.firstColumn) covered.add(row to column)
                }
            }
        }

        val pages = mutableListOf<MutablePage>()
        var current = MutablePage()
        var y = page.marginTopPt
        var started = false

        fun flush() {
            pages.add(current)
        }

        for (row in sheet.rows.sortedBy { it.index }) {
            val height = row.heightPt
            if (y + height > bottom && started) {
                flush()
                current = MutablePage()
                y = page.marginTopPt
            }
            for (cell in row.cells) {
                if (covered.contains(row.index to cell.column)) continue
                val columnStart = columnX[cell.column] ?: continue
                val merge = mergeByAnchor[row.index to cell.column]
                val width = if (merge == null) {
                    widths[cell.column] ?: 0f
                } else {
                    (merge.firstColumn..merge.lastColumn).sumOf { widths[it]?.toDouble() ?: 0.0 }.toFloat()
                }
                val boxHeight = if (merge == null) {
                    height
                } else {
                    (merge.firstRow..merge.lastRow).sumOf { rowHeights[it]?.toDouble() ?: 0.0 }.toFloat()
                }
                current.frames.add(PlannedFrame(columnStart, y, width, boxHeight, false))
                val available = width - CELL_PADDING_PT * 2
                val textWidth = metrics.widthPt(cell.text, cell.sizePtOrDefault(), cell.bold)
                if (textWidth > available) notes.add(XlsxNote(XlsxNote.CELL_TEXT_CLIPPED, cell.text.take(20)))
                val x = when (cell.align) {
                    XlsxAlign.START -> columnStart + CELL_PADDING_PT
                    XlsxAlign.CENTER -> columnStart + ((width - textWidth) / 2f).coerceAtLeast(CELL_PADDING_PT)
                    XlsxAlign.END -> columnStart + (width - CELL_PADDING_PT - textWidth).coerceAtLeast(CELL_PADDING_PT)
                }
                current.lines.add(
                    PlannedLine(
                        x,
                        y + CELL_PADDING_PT,
                        textWidth,
                        listOf(PlannedSpan(cell.text, cell.sizePtOrDefault(), cell.bold, cell.italic))
                    )
                )
            }
            y += height
            started = true
        }
        flush()
        return pages.map { it.freeze(page) }
    }

    private fun XlsxCell.sizePtOrDefault(): Float = 11f

    private class MutablePage {
        val lines = mutableListOf<PlannedLine>()
        val frames = mutableListOf<PlannedFrame>()

        fun freeze(page: PageGeometry): PlannedPage =
            PlannedPage(page.widthPt, page.heightPt, lines.toList(), frames.toList())
    }
}
