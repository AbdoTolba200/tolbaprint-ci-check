package com.mtolba.printerhubpro.office

/**
 * Lays a [DocxDocument] onto pages.
 *
 * Three decisions live here and nowhere else, which is why they are the three the tests pin:
 *
 * 1. Wrapping. Words are measured one at a time and a line is closed when the next word would pass
 *    the text width. Nothing is cut inside a word, in any script: the split is on whitespace, so an
 *    Arabic paragraph wraps the same way a Latin one does and the bidi ordering stays the platform's
 *    job at paint time.
 * 2. Table continuation. A row that does not fit starts a new page, and the table's header rows are
 *    placed again at the top of that page. A header that merely exists is not the same as a header
 *    that comes back, and only the plan can tell the two apart.
 * 3. Explicit breaks. A paragraph that Word marked with a page break starts a page, whether or not
 *    the previous page was full.
 */
object DocxLayout {

    private const val CELL_PADDING_PT = 2f

    fun plan(document: DocxDocument, metrics: TextMetrics): PagePlan {
        val notes = document.notes.toMutableList()
        if (document.blocks.any { it is DocxBlock.Paragraph && it.align == DocxAlign.JUSTIFY }) {
            notes.add(DocxNote(DocxNote.ALIGN_JUSTIFY_AS_START, "justified paragraphs are laid out flush start"))
        }
        val layouter = Layouter(document.page, metrics, notes)
        for (block in document.blocks) {
            when (block) {
                is DocxBlock.Paragraph -> layouter.paragraph(block, document.page.marginLeftPt, document.page.textWidthPt)
                is DocxBlock.Table -> layouter.table(block)
            }
        }
        return layouter.finish()
    }

    private class Layouter(
        private val page: PageGeometry,
        private val metrics: TextMetrics,
        private val notes: MutableList<DocxNote>
    ) {
        private val pages = mutableListOf<MutablePage>()
        private var current = MutablePage()
        private var y = page.marginTopPt
        private var started = false

        private val pageBottom = page.heightPt - page.marginBottomPt
        private val left = page.marginLeftPt
        private val textWidth = page.textWidthPt

        fun finish(): PagePlan {
            if (started || pages.isEmpty()) flush()
            return PagePlan(pages.map { it.freeze() }, notes.toList())
        }

        fun paragraph(block: DocxBlock.Paragraph, x: Float, width: Float) {
            if (block.breakBefore && started) newPage()
            val lines = wrap(block, width)
            for (line in lines) {
                val height = metrics.lineHeightPt(line.sizePt)
                if (y + height > pageBottom && started) newPage()
                val lineX = when (block.align) {
                    DocxAlign.CENTER -> x + ((width - line.widthPt) / 2f).coerceAtLeast(0f)
                    DocxAlign.END -> x + (width - line.widthPt).coerceAtLeast(0f)
                    else -> x
                }
                current.lines.add(PlannedLine(lineX, y, line.widthPt, line.spans))
                y += height
                started = true
            }
        }

        fun table(block: DocxBlock.Table) {
            val columnWidths = columnWidths(block)
            val columnX = FloatArray(columnWidths.size)
            var running = left
            for (i in columnWidths.indices) {
                columnX[i] = running
                running += columnWidths[i]
            }
            val headerCount = block.headerRows.coerceIn(0, block.rows.size)
            val headers = block.rows.subList(0, headerCount)

            for ((index, row) in block.rows.withIndex()) {
                val height = rowHeight(row, columnWidths)
                if (y + height > pageBottom && started && height <= page.textHeightPt) {
                    newPage()
                    if (index >= headerCount) {
                        for (header in headers) {
                            placeRow(header, columnWidths, columnX)
                        }
                    }
                }
                placeRow(row, columnWidths, columnX)
            }
        }

        private fun placeRow(row: DocxRow, widths: List<Float>, xs: FloatArray) {
            val height = rowHeight(row, widths)
            var column = 0
            for (cell in row.cells) {
                if (column >= widths.size) break
                val span = cell.colSpan.coerceAtMost(widths.size - column)
                val width = (0 until span).sumOf { widths[column + it].toDouble() }.toFloat()
                if (cell.merge != DocxMerge.CONTINUE) {
                    current.frames.add(PlannedFrame(xs[column], y, width, height, row.header))
                    var cellY = y + CELL_PADDING_PT
                    for (inner in cell.blocks) {
                        if (inner !is DocxBlock.Paragraph) continue
                        for (line in wrap(inner, width - CELL_PADDING_PT * 2)) {
                            current.lines.add(
                                PlannedLine(
                                    xs[column] + CELL_PADDING_PT,
                                    cellY,
                                    line.widthPt,
                                    line.spans
                                )
                            )
                            cellY += metrics.lineHeightPt(line.sizePt)
                        }
                    }
                }
                column += span
            }
            y += height
            started = true
        }

        private fun rowHeight(row: DocxRow, widths: List<Float>): Float {
            var tallest = metrics.lineHeightPt(11f)
            var column = 0
            for (cell in row.cells) {
                if (column >= widths.size) break
                val span = cell.colSpan.coerceAtMost(widths.size - column)
                val width = (0 until span).sumOf { widths[column + it].toDouble() }.toFloat()
                var height = 0f
                for (inner in cell.blocks) {
                    if (inner !is DocxBlock.Paragraph) continue
                    for (line in wrap(inner, width - CELL_PADDING_PT * 2)) {
                        height += metrics.lineHeightPt(line.sizePt)
                    }
                }
                tallest = maxOf(tallest, height + CELL_PADDING_PT * 2)
                column += span
            }
            return tallest
        }

        private fun columnWidths(block: DocxBlock.Table): List<Float> {
            if (block.gridPt.isNotEmpty()) return block.gridPt
            val columns = block.rows.maxOfOrNull { row -> row.cells.sumOf { it.colSpan } } ?: 1
            val safe = columns.coerceAtLeast(1)
            notes.add(DocxNote(DocxNote.TABLE_WITHOUT_GRID_SPLIT_EVENLY, "$safe equal columns"))
            return List(safe) { textWidth / safe }
        }

        private fun newPage() {
            flush()
            current = MutablePage()
            y = page.marginTopPt
            started = false
        }

        private fun flush() {
            pages.add(current)
        }

        private inner class MutablePage {
            val lines = mutableListOf<PlannedLine>()
            val frames = mutableListOf<PlannedFrame>()

            fun freeze(): PlannedPage =
                PlannedPage(page.widthPt, page.heightPt, lines.toList(), frames.toList())
        }

        private data class WrappedLine(val spans: List<PlannedSpan>, val widthPt: Float) {
            /** The largest size on the line, which is what its height comes from. */
            val sizePt: Float get() = spans.maxOfOrNull { it.sizePt } ?: 11f
        }

        /**
         * Splits a paragraph into lines that fit [width]. Hard breaks inside a run are honoured
         * first, then words are added while they fit. A word longer than the line is placed on its
         * own line rather than being cut, because a cut word is a lie about the document.
         */
        private fun wrap(block: DocxBlock.Paragraph, width: Float): List<WrappedLine> {
            val out = mutableListOf<WrappedLine>()
            data class Piece(val runIndex: Int, val span: PlannedSpan, val widthPt: Float)
            val line = mutableListOf<Piece>()
            val word = mutableListOf<Piece>()
            val gap = mutableListOf<Piece>()
            var lineWidth = 0f
            var wordWidth = 0f
            var gapWidth = 0f

            fun clearGap() {
                gap.clear()
                gapWidth = 0f
            }

            fun appendGap() {
                line.addAll(gap)
                lineWidth += gapWidth
                clearGap()
            }

            fun closeLine() {
                if (line.isEmpty()) return
                val spans = mutableListOf<PlannedSpan>()
                var index = 0
                while (index < line.size) {
                    val first = line[index++]
                    val text = StringBuilder(first.span.text)
                    while (index < line.size && line[index].runIndex == first.runIndex) {
                        text.append(line[index++].span.text)
                    }
                    spans.add(first.span.copy(text = text.toString()))
                }
                out.add(WrappedLine(spans, lineWidth))
                line.clear()
                lineWidth = 0f
            }

            fun finishWord() {
                if (word.isEmpty()) return
                if (line.isNotEmpty() && lineWidth + gapWidth + wordWidth > width) {
                    closeLine()
                    // Only a separator consumed by a soft wrap is omitted.
                    clearGap()
                }
                appendGap()
                line.addAll(word)
                lineWidth += wordWidth
                word.clear()
                wordWidth = 0f
            }

            for ((runIndex, run) in block.runs.withIndex()) {
                val source = run.text
                var start = 0
                while (start < source.length) {
                    val first = source[start]
                    if (first == '\n') {
                        finishWord()
                        appendGap()
                        closeLine()
                        start++
                        continue
                    }
                    val space = first == ' '
                    var end = start + 1
                    while (end < source.length && source[end] != '\n' && (source[end] == ' ') == space) end++
                    if (space) finishWord()
                    val span = PlannedSpan(source.substring(start, end), run.sizePt, run.bold, run.italic)
                    val piece = Piece(runIndex, span, metrics.widthPt(span.text, span.sizePt, span.bold))
                    if (space) {
                        gap.add(piece)
                        gapWidth += piece.widthPt
                    } else {
                        word.add(piece)
                        wordWidth += piece.widthPt
                    }
                    start = end
                }
            }
            finishWord()
            appendGap()
            closeLine()
            return out
        }
    }
}
