package com.mtolba.printerhubpro.office

/**
 * Reads `word/document.xml` into [DocxDocument].
 *
 * What this reader claims: paragraph text, bold, italic, run size, paragraph alignment, explicit
 * page breaks, and tables with declared column widths, merged cells across columns and repeated
 * header rows. What it does not claim, it says out loud through [DocxNote] rather than rendering
 * something that looks like the original.
 *
 * Styles are the important admission. A document can put bold on a character style and leave every
 * run bare, and then a reader that only looks at direct formatting prints the text plain while the
 * page looks finished. That case is detected (`w:pStyle`/`w:rStyle`) and reported as
 * [DocxNote.STYLE_NOT_RESOLVED]; it is not resolved from `styles.xml` in this slice.
 *
 * Every measurement is converted once, on the way in: Word states lengths in twentieths of a point
 * and font sizes in half-points, and nothing past this file deals in either unit.
 */
object DocxReader {

    private const val DOCUMENT_PART = "word/document.xml"
    private const val TWIPS_PER_POINT = 20f
    private const val DEFAULT_SIZE_PT = 11f

    fun read(bytes: ByteArray): DocxRead {
        return when (val packageResult = OfficePackage.read(bytes, setOf(DOCUMENT_PART))) {
            is OfficePackage.Result.Refused -> {
                val code = if (packageResult.code == "PACKAGE_HAS_NO_WANTED_PART") {
                    DocxRefusal.NO_DOCUMENT_PART
                } else {
                    DocxRefusal.NOT_A_PACKAGE
                }
                DocxRead.Refused(DocxRefusal(code, "${packageResult.code}: ${packageResult.detail}"))
            }

            is OfficePackage.Result.Ok -> {
                val xml = packageResult.entries[DOCUMENT_PART]?.toString(Charsets.UTF_8)
                    ?: return DocxRead.Refused(
                        DocxRefusal(DocxRefusal.NO_DOCUMENT_PART, "no $DOCUMENT_PART in the package")
                    )
                // A part that is not structurally whole is refused here, before anything is read
                // out of it: a truncated document must never print as a shorter complete one.
                OfficeXml.firstProblem(xml)?.let { problem ->
                    return DocxRead.Refused(DocxRefusal(DocxRefusal.MALFORMED, problem))
                }
                parse(xml)
            }
        }
    }

    private fun parse(xml: String): DocxRead {
        val notes = LinkedHashMap<String, Int>()
        fun note(code: String) {
            notes[code] = (notes[code] ?: 0) + 1
        }

        var page = PageGeometry.A4
        var sectPrCount = 0
        val stack = ArrayDeque<Node>()
        val root = Node.Body()
        stack.addLast(root)

        val tags = XmlTags(xml)
        while (true) {
            val tag = tags.next() ?: break
            val top = stack.last()

            if (tag.closing) {
                // Only the tag that closes the element this node was opened by pops it. Anything
                // else, such as `</w:rPr>` or `</w:t>`, closes something inside the node.
                if (top.element != tag.local) {
                    if (tag.local == "t") {
                        val run = stack.last()
                        if (run is Node.Run) run.text.append(tags.text)
                    }
                    continue
                }
                if (tag.local == "t") {
                    val run = stack.last()
                    if (run is Node.Run) run.text.append(tags.text)
                }
                close(stack, ::note)
                continue
            }

            when (tag.local) {
                "p" -> {
                    stack.addLast(Node.Para((top as? Node.Para)?.paragraphSizePt() ?: DEFAULT_SIZE_PT))
                    if (tag.selfClosing) close(stack, ::note)
                }

                "r" -> {
                    val parent = stack.last()
                    val size = if (parent is Node.Para) parent.paragraphSizePt() else DEFAULT_SIZE_PT
                    stack.addLast(Node.Run(size))
                    if (tag.selfClosing) close(stack, ::note)
                }

                "tab" -> {
                    val run = stack.last()
                    if (run is Node.Run) run.text.append('\t')
                }

                "br" -> {
                    if (tag.attr("type") == "page") {
                        // The break sits inside a run, so the paragraph it breaks is found down the
                        // stack rather than assumed to be on top.
                        val para = stack.toList().lastOrNull { it is Node.Para } as? Node.Para
                        para?.markPageBreak()
                    } else {
                        val run = stack.last()
                        if (run is Node.Run) run.text.append('\n')
                    }
                }

                "jc" -> {
                    val para = stack.last()
                    if (para is Node.Para) para.align = alignOf(tag.attr("val"))
                }

                "b" -> {
                    val run = stack.last()
                    if (run is Node.Run) run.bold = onOff(tag.attr("val"))
                }

                "i" -> {
                    val run = stack.last()
                    if (run is Node.Run) run.italic = onOff(tag.attr("val"))
                }

                "sz", "szCs" -> {
                    val half = tag.attrInt("val")
                    val size = if (half == null) 0f else half / 2f
                    if (size > 0f) {
                        when (val target = stack.last()) {
                            is Node.Run -> if (tag.local == "sz" || target.sizePt == DEFAULT_SIZE_PT) {
                                target.sizePt = size
                            }

                            is Node.Para -> if (tag.local == "sz" || target.paragraphSizePt() == DEFAULT_SIZE_PT) {
                                target.sizePt = size
                            }

                            else -> Unit
                        }
                    }
                }

                "pStyle", "rStyle" -> note(DocxNote.STYLE_NOT_RESOLVED)
                "u", "color", "highlight", "vertAlign", "shd" -> note(DocxNote.RUN_FORMATTING_NOT_RENDERED)
                "drawing", "pict", "object" -> note(DocxNote.IMAGE_NOT_DRAWN)
                "txbxContent" -> note(DocxNote.TEXT_BOX_FLATTENED)
                "footnoteReference", "endnoteReference" -> note(DocxNote.FOOTNOTE_NOT_RENDERED)

                "tbl" -> {
                    stack.addLast(Node.Table())
                    if (tag.selfClosing) close(stack, ::note)
                }

                "tr" -> {
                    stack.addLast(Node.Row())
                    if (tag.selfClosing) close(stack, ::note)
                }

                "tblHeader" -> {
                    val row = stack.last()
                    if (row is Node.Row) row.header = true
                }

                "tc" -> {
                    stack.addLast(Node.Cell())
                    if (tag.selfClosing) close(stack, ::note)
                }

                "gridSpan" -> {
                    val cell = stack.last()
                    val span = tag.attrInt("val") ?: 1
                    if (cell is Node.Cell && span > 1) cell.span = span
                }

                "vMerge" -> {
                    val cell = stack.last()
                    if (cell is Node.Cell) {
                        cell.merge = if (tag.attr("val") == "restart") {
                            DocxMerge.RESTART
                        } else {
                            DocxMerge.CONTINUE
                        }
                    }
                }

                "gridCol" -> {
                    val table = stack.last()
                    val twips = tag.attrInt("w") ?: 0
                    if (table is Node.Table) table.grid.add(twips / TWIPS_PER_POINT)
                }

                "pgSz" -> {
                    val w = tag.attrInt("w") ?: 0
                    val h = tag.attrInt("h") ?: 0
                    if (w > 0 && h > 0) {
                        page = page.copy(
                            widthPt = w / TWIPS_PER_POINT,
                            heightPt = h / TWIPS_PER_POINT
                        )
                    }
                }

                "pgMar" -> {
                    page = page.copy(
                        marginTopPt = (tag.attrInt("top") ?: 0) / TWIPS_PER_POINT,
                        marginRightPt = (tag.attrInt("right") ?: 0) / TWIPS_PER_POINT,
                        marginBottomPt = (tag.attrInt("bottom") ?: 0) / TWIPS_PER_POINT,
                        marginLeftPt = (tag.attrInt("left") ?: 0) / TWIPS_PER_POINT
                    )
                }

                "sectPr" -> {
                    sectPrCount++
                    if (sectPrCount > 1) note(DocxNote.SECOND_SECTION_IGNORED)
                }
            }
        }

        // A body that never closed cleanly still yields what was read; what it cannot yield is a
        // document, and that is refused rather than printed blank.
        val blocks = root.blocks.toList()
        val hasText = blocks.any { blockHasText(it) }
        if (!hasText) {
            return DocxRead.Refused(
                DocxRefusal(
                    DocxRefusal.NO_READABLE_TEXT,
                    "the body has no paragraph text this reader can render"
                )
            )
        }
        return DocxRead.Ok(
            DocxDocument(page, blocks, notes.map { DocxNote(it.key, "${it.value}") })
        )
    }

    /** Pops the node on top and folds it into its parent. */
    private fun close(stack: ArrayDeque<Node>, note: (String) -> Unit) {
        when (val top = stack.last()) {
            is Node.Run -> {
                stack.removeLast()
                val run = top.toRun()
                val parent = stack.last()
                if (parent is Node.Para) parent.addRun(run)
            }

            is Node.Para -> {
                stack.removeLast()
                val produced = top.toBlocks()
                val parent = stack.last()
                when (parent) {
                    is Node.Body -> parent.blocks.addAll(produced)
                    is Node.Cell -> parent.blocks.addAll(produced)
                    else -> Unit
                }
            }

            is Node.Cell -> {
                stack.removeLast()
                val cell = DocxCell(top.blocks.toList(), top.span, top.merge)
                if (top.merge == DocxMerge.CONTINUE) note(DocxNote.VERTICAL_MERGE_HEIGHT_NOT_SPANNED)
                val parent = stack.last()
                if (parent is Node.Row) parent.cells.add(cell)
            }

            is Node.Row -> {
                stack.removeLast()
                val row = DocxRow(top.cells.toList(), top.header)
                val parent = stack.last()
                if (parent is Node.Table) {
                    parent.rows.add(row)
                    if (row.header) parent.headerRows++
                }
            }

            is Node.Table -> {
                stack.removeLast()
                val table = DocxBlock.Table(
                    top.rows.toList(),
                    top.grid.toList(),
                    top.headerRows
                )
                val parent = stack.last()
                if (parent is Node.Cell) {
                    // A table inside a cell is flattened to its text: this slice lays out
                    // paragraphs in a cell, not a table in a cell.
                    note(DocxNote.NESTED_TABLE_FLATTENED)
                    for (row in table.rows) {
                        for (cell in row.cells) parent.blocks.addAll(cell.blocks)
                    }
                } else {
                    parent.blocks.add(table)
                }
            }

            is Node.Body -> Unit
        }
    }

    private fun blockHasText(block: DocxBlock): Boolean = when (block) {
        is DocxBlock.Paragraph -> block.runs.any { it.text.isNotBlank() }
        is DocxBlock.Table -> block.rows.any { row ->
            row.cells.any { cell -> cell.blocks.any { blockHasText(it) } }
        }
    }

    private fun alignOf(value: String?): DocxAlign = when (value?.lowercase()) {
        "center" -> DocxAlign.CENTER
        "right", "end" -> DocxAlign.END
        "both", "justify" -> DocxAlign.JUSTIFY
        else -> DocxAlign.START
    }

    private fun onOff(value: String?): Boolean = when (value?.lowercase()) {
        "0", "false", "off" -> false
        else -> true
    }

    private sealed class Node {
        abstract val blocks: MutableList<DocxBlock>
        abstract val element: String

        class Body : Node() {
            override val blocks = mutableListOf<DocxBlock>()
            override val element = "body"
        }

        class Para(var sizePt: Float) : Node() {
            override val blocks = mutableListOf<DocxBlock>()
            override val element = "p"
            val runs = mutableListOf<DocxRun>()
            var align = DocxAlign.START
            var breakBefore = false
            private var breakAfterRuns = 0

            fun paragraphSizePt(): Float = sizePt

            fun addRun(run: DocxRun) {
                if (run.text.isEmpty()) return
                runs.add(run)
            }

            fun markPageBreak() {
                if (runs.isEmpty()) breakBefore = true else breakAfterRuns = runs.size
            }

            fun toBlocks(): List<DocxBlock> {
                if (breakAfterRuns in 1 until runs.size) {
                    val head = runs.subList(0, breakAfterRuns).toList()
                    val tail = runs.subList(breakAfterRuns, runs.size).toList()
                    return listOf(
                        DocxBlock.Paragraph(head, align, breakBefore),
                        DocxBlock.Paragraph(tail, align, true)
                    )
                }
                return listOf(DocxBlock.Paragraph(runs.toList(), align, breakBefore))
            }
        }

        class Run(var sizePt: Float) : Node() {
            override val blocks = mutableListOf<DocxBlock>()
            override val element = "r"
            val text = StringBuilder()
            var bold = false
            var italic = false

            fun toRun(): DocxRun = DocxRun(text.toString(), bold, italic, sizePt)
        }

        class Table : Node() {
            override val blocks = mutableListOf<DocxBlock>()
            override val element = "tbl"
            val rows = mutableListOf<DocxRow>()
            val grid = mutableListOf<Float>()
            var headerRows = 0
        }

        class Row : Node() {
            override val blocks = mutableListOf<DocxBlock>()
            override val element = "tr"
            val cells = mutableListOf<DocxCell>()
            var header = false
        }

        class Cell : Node() {
            override val blocks = mutableListOf<DocxBlock>()
            override val element = "tc"
            var span = 1
            var merge = DocxMerge.NONE
        }
    }
}
