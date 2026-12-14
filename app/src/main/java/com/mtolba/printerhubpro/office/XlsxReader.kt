package com.mtolba.printerhubpro.office

/**
 * Reads an XLSX workbook into [XlsxWorkbook].
 *
 * The package is opened through the same [OfficePackage] bounds the DOCX reader uses: same part
 * count, same per-part and total expansion limits, same ratio guard. Nothing here widens them, so a
 * workbook that would cost too much to expand is refused by the same code a document would be.
 *
 * What it claims: column widths, row heights, cell text, bold and italic, alignment by cell type,
 * merged ranges, sheet page setup, and a declared set of number formats. What it does not claim is
 * in [XlsxNote], and the two that must never become a number are a format it does not know and a
 * formula with no cached result: the first prints the raw value, the second prints the formula
 * itself, and both say so.
 */
object XlsxReader {

    private const val WORKBOOK_PART = "xl/workbook.xml"
    private const val RELS_PART = "xl/_rels/workbook.xml.rels"
    private const val SHARED_STRINGS_PART = "xl/sharedStrings.xml"
    private const val STYLES_PART = "xl/styles.xml"

    private const val MAX_SHEETS = 32
    private const val MAX_ROWS = 20_000
    private const val MAX_COLUMNS = 256

    /** Excel's default column width is 8.43 characters, which is 64 pixels, which is 48 points. */
    private const val DEFAULT_COLUMN_WIDTH_PT = 48f
    private const val DEFAULT_ROW_HEIGHT_PT = 15f

    /**
     * Excel states a column width in characters of the default font. The documented conversion is
     * pixels = round(characters * maximum digit width + 5), with a maximum digit width of 7 pixels
     * for the default font at 96 dpi, and points = pixels * 72 / 96.
     */
    fun widthPtForCharacters(characters: Float): Float {
        val pixels = Math.round(characters * 7f) + 5
        return pixels * 0.75f
    }

    fun read(bytes: ByteArray): XlsxRead {
        val first = when (val read = OfficePackage.read(bytes, setOf(WORKBOOK_PART, RELS_PART, SHARED_STRINGS_PART, STYLES_PART))) {
            is OfficePackage.Result.Refused -> return XlsxRead.Refused(
                XlsxRefusal(
                    if (read.code == "PACKAGE_HAS_NO_WANTED_PART") XlsxRefusal.NO_WORKBOOK_PART else XlsxRefusal.NOT_A_PACKAGE,
                    "${read.code}: ${read.detail}"
                )
            )

            is OfficePackage.Result.Ok -> read.entries
        }

        val workbookXml = first[WORKBOOK_PART]?.toString(Charsets.UTF_8)
            ?: return XlsxRead.Refused(
                XlsxRefusal(XlsxRefusal.NO_WORKBOOK_PART, "no $WORKBOOK_PART in the package")
            )
        val notes = LinkedHashMap<String, Int>()
        fun note(code: String) {
            notes[code] = (notes[code] ?: 0) + 1
        }

        OfficeXml.firstProblem(workbookXml)?.let { problem ->
            return XlsxRead.Refused(XlsxRefusal(XlsxRefusal.MALFORMED, problem))
        }
        val sheetRefs = sheetRefs(workbookXml, ::note)
        if (sheetRefs.isEmpty()) {
            return XlsxRead.Refused(XlsxRefusal(XlsxRefusal.NO_SHEETS, "the workbook lists no sheets"))
        }
        val targets = relTargets(first[RELS_PART]?.toString(Charsets.UTF_8))
        val shared = sharedStrings(first[SHARED_STRINGS_PART]?.toString(Charsets.UTF_8), ::note)
        val styles = styles(first[STYLES_PART]?.toString(Charsets.UTF_8))

        val wanted = sheetRefs.mapNotNull { targets[it.relationshipId] }.map { resolvePart(it) }.toSet()
        val parts = when (val read = OfficePackage.read(bytes, wanted)) {
            is OfficePackage.Result.Refused -> return XlsxRead.Refused(
                XlsxRefusal(XlsxRefusal.NOT_A_PACKAGE, "${read.code}: ${read.detail}")
            )

            is OfficePackage.Result.Ok -> read.entries
        }

        val sheets = mutableListOf<XlsxSheet>()
        for (ref in sheetRefs.take(MAX_SHEETS)) {
            val target = targets[ref.relationshipId] ?: continue
            val xml = parts[resolvePart(target)]?.toString(Charsets.UTF_8)
            if (xml == null) {
                note(XlsxNote.SHEET_NOT_READ)
                continue
            }
            // A sheet that is not structurally whole is refused rather than printed short.
            OfficeXml.firstProblem(xml)?.let { problem ->
                return XlsxRead.Refused(XlsxRefusal(XlsxRefusal.MALFORMED, "${ref.name}: $problem"))
            }
            sheets.add(readSheet(ref.name, xml, shared, styles, ::note))
        }
        if (sheets.isEmpty()) {
            return XlsxRead.Refused(
                XlsxRefusal(XlsxRefusal.NO_SHEETS, "none of the listed sheets could be read")
            )
        }
        val hasText = sheets.any { sheet -> sheet.rows.any { row -> row.cells.any { it.text.isNotBlank() } } }
        if (!hasText) {
            return XlsxRead.Refused(
                XlsxRefusal(XlsxRefusal.NO_CELL_TEXT, "no sheet carries cell text this reader can render")
            )
        }
        return XlsxRead.Ok(
            XlsxWorkbook(sheets, notes.map { XlsxNote(it.key, "${it.value}") })
        )
    }

    private data class SheetRef(val name: String, val relationshipId: String)

    private fun sheetRefs(xml: String, note: (String) -> Unit): List<SheetRef> {
        val out = mutableListOf<SheetRef>()
        val tags = XmlTags(xml)
        var inDefinedNames = false
        while (true) {
            val tag = tags.next() ?: break
            when {
                tag.closing && tag.local == "definedNames" -> inDefinedNames = false
                !tag.closing && tag.local == "definedNames" -> inDefinedNames = true
                !tag.closing && tag.local == "definedName" && inDefinedNames -> {
                    // Print titles are a repeat-header instruction this slice does not apply.
                    if (tag.attr("name")?.contains("Print_Titles") == true) {
                        note(XlsxNote.PRINT_TITLES_NOT_REPEATED)
                    }
                }

                !tag.closing && tag.local == "sheet" -> {
                    val name = tag.attr("name") ?: continue
                    val id = tag.attr("id") ?: continue
                    out.add(SheetRef(name, id))
                }
            }
        }
        return out
    }

    private fun relTargets(xml: String?): Map<String, String> {
        if (xml == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        val tags = XmlTags(xml)
        while (true) {
            val tag = tags.next() ?: break
            if (tag.closing || tag.local != "Relationship") continue
            val id = tag.attr("Id") ?: continue
            val target = tag.attr("Target") ?: continue
            out[id] = target
        }
        return out
    }

    private fun resolvePart(target: String): String {
        val cleaned = target.trim()
        if (cleaned.startsWith("/")) return cleaned.drop(1)
        if (cleaned.startsWith("xl/")) return cleaned
        return "xl/$cleaned"
    }

    private fun sharedStrings(xml: String?, note: (String) -> Unit): List<String> {
        if (xml == null) return emptyList()
        val out = mutableListOf<String>()
        val tags = XmlTags(xml)
        val current = StringBuilder()
        var inItem = false
        var runs = 0
        while (true) {
            val tag = tags.next() ?: break
            when {
                !tag.closing && tag.local == "si" -> {
                    current.setLength(0)
                    inItem = true
                    runs = 0
                }

                !tag.closing && tag.local == "r" && inItem -> runs++

                tag.closing && tag.local == "t" && inItem -> current.append(tags.text)
                tag.closing && tag.local == "si" && inItem -> {
                    if (runs > 1) note(XlsxNote.RICH_TEXT_FLATTENED)
                    out.add(current.toString())
                    inItem = false
                }
            }
        }
        return out
    }

    private class Styles(
        val formats: Map<Int, String>,
        val bold: List<Boolean>,
        val italic: List<Boolean>,
        val cellXfs: List<Pair<Int, Int>>
    )

    private fun styles(xml: String?): Styles {
        if (xml == null) return Styles(emptyMap(), emptyList(), emptyList(), emptyList())
        val formats = LinkedHashMap<Int, String>()
        val bold = mutableListOf<Boolean>()
        val italic = mutableListOf<Boolean>()
        val xfs = mutableListOf<Pair<Int, Int>>()
        var inFonts = false
        var inCellXfs = false
        var fontBold = false
        var fontItalic = false
        var fontOpen = false
        val tags = XmlTags(xml)
        while (true) {
            val tag = tags.next() ?: break
            when {
                !tag.closing && tag.local == "fonts" -> inFonts = true
                tag.closing && tag.local == "fonts" -> inFonts = false
                !tag.closing && tag.local == "cellXfs" -> inCellXfs = true
                tag.closing && tag.local == "cellXfs" -> inCellXfs = false
                !tag.closing && tag.local == "numFmt" -> {
                    val id = tag.attrInt("numFmtId") ?: continue
                    val code = tag.attr("formatCode") ?: continue
                    formats[id] = code
                }

                !tag.closing && tag.local == "font" && inFonts -> {
                    fontOpen = true
                    fontBold = false
                    fontItalic = false
                    // A self-closing <font/> is a real, plain font and keeps its place in the list;
                    // without this the indices after it shift and every later font is misread.
                    if (tag.selfClosing) {
                        bold.add(false)
                        italic.add(false)
                        fontOpen = false
                    }
                }

                tag.closing && tag.local == "font" && inFonts -> {
                    if (fontOpen) {
                        bold.add(fontBold)
                        italic.add(fontItalic)
                    }
                    fontOpen = false
                }

                !tag.closing && tag.local == "b" && inFonts && fontOpen -> fontBold = onOff(tag.attr("val"))
                !tag.closing && tag.local == "i" && inFonts && fontOpen -> fontItalic = onOff(tag.attr("val"))
                !tag.closing && tag.local == "xf" && inCellXfs -> {
                    xfs.add((tag.attrInt("numFmtId") ?: 0) to (tag.attrInt("fontId") ?: 0))
                }
            }
        }
        return Styles(formats, bold, italic, xfs)
    }

    private fun onOff(value: String?): Boolean = when (value?.lowercase()) {
        "0", "false", "off" -> false
        else -> true
    }

    private fun readSheet(
        name: String,
        xml: String,
        shared: List<String>,
        styles: Styles,
        note: (String) -> Unit
    ): XlsxSheet {
        val columnWidths = LinkedHashMap<Int, Float>()
        val rows = mutableListOf<XlsxRow>()
        val merges = mutableListOf<XlsxMerge>()
        var page = PageGeometry.A4
        var landscape = false
        var fitToWidth = false

        var rowIndex = -1
        var rowHeight = DEFAULT_ROW_HEIGHT_PT
        val cells = mutableListOf<XlsxCell>()
        var cellColumn = -1
        var cellType = ""
        var cellStyle = 0
        var value = StringBuilder()
        var formula = StringBuilder()
        var inline = StringBuilder()
        var inFormula = false
        var inInline = false

        fun finishCell() {
            if (cellColumn < 0) return
            val cell = buildCell(cellColumn, cellType, cellStyle, value.toString(), formula.toString(), inline.toString(), shared, styles, note)
            if (cell != null) cells.add(cell)
            cellColumn = -1
            cellType = ""
            cellStyle = 0
            value = StringBuilder()
            formula = StringBuilder()
            inline = StringBuilder()
        }

        fun finishRow() {
            if (rowIndex < 0) return
            if (rows.size >= MAX_ROWS) {
                note(XlsxNote.ROW_LIMIT_REACHED)
                return
            }
            rows.add(XlsxRow(rowIndex, rowHeight, cells.toList()))
            cells.clear()
            rowIndex = -1
            rowHeight = DEFAULT_ROW_HEIGHT_PT
        }

        val tags = XmlTags(xml)
        while (true) {
            val tag = tags.next() ?: break
            when {
                tag.closing && tag.local == "v" -> Unit
                tag.closing && tag.local == "f" -> inFormula = false
                tag.closing && tag.local == "is" -> inInline = false

                tag.closing && tag.local == "t" -> {
                    if (inInline) inline.append(tags.text)
                }

                !tag.closing && tag.local == "f" -> inFormula = true
                !tag.closing && tag.local == "is" -> inInline = true

                !tag.closing && tag.local == "col" -> {
                    val min = tag.attrInt("min") ?: continue
                    val max = tag.attrInt("max") ?: min
                    val width = tag.attr("width")?.toFloatOrNull()
                    if (width != null && width > 0f) {
                        for (index in min..max) {
                            if (index - 1 < MAX_COLUMNS) columnWidths[index - 1] = widthPtForCharacters(width)
                        }
                    }
                }

                !tag.closing && tag.local == "row" -> {
                    finishRow()
                    rowIndex = (tag.attrInt("r") ?: (rows.size + 1)) - 1
                    rowHeight = tag.attr("ht")?.toFloatOrNull() ?: DEFAULT_ROW_HEIGHT_PT
                }

                tag.closing && tag.local == "row" -> finishRow()

                !tag.closing && tag.local == "c" -> {
                    finishCell()
                    cellColumn = columnOf(tag.attr("r")) ?: (cells.size)
                    cellType = tag.attr("t") ?: ""
                    cellStyle = tag.attrInt("s") ?: 0
                }

                tag.closing && tag.local == "c" -> finishCell()

                !tag.closing && tag.local == "mergeCell" -> {
                    val ref = tag.attr("ref") ?: continue
                    val merge = parseMerge(ref)
                    if (merge != null) merges.add(merge)
                }

                !tag.closing && tag.local == "pageSetup" -> {
                    when (tag.attrInt("paperSize")) {
                        1 -> page = PageGeometry(612f, 792f, page.marginLeftPt, page.marginTopPt, page.marginRightPt, page.marginBottomPt)
                        9 -> page = PageGeometry(595f, 842f, page.marginLeftPt, page.marginTopPt, page.marginRightPt, page.marginBottomPt)
                    }
                    landscape = tag.attr("orientation")?.equals("landscape", ignoreCase = true) == true
                    val fit = tag.attrInt("fitToWidth") ?: 0
                    if (fit > 0) {
                        fitToWidth = true
                        note(XlsxNote.FIT_TO_PAGE_NOT_APPLIED)
                    }
                }

                !tag.closing && tag.local == "pageMargins" -> {
                    page = page.copy(
                        marginLeftPt = tag.attr("left")?.toFloatOrNull()?.times(72f) ?: page.marginLeftPt,
                        marginRightPt = tag.attr("right")?.toFloatOrNull()?.times(72f) ?: page.marginRightPt,
                        marginTopPt = tag.attr("top")?.toFloatOrNull()?.times(72f) ?: page.marginTopPt,
                        marginBottomPt = tag.attr("bottom")?.toFloatOrNull()?.times(72f) ?: page.marginBottomPt
                    )
                }
            }

            // Cell payload text arrives with the closing tag, the same rule as the DOCX scanner.
            if (tag.closing) {
                when (tag.local) {
                    "v" -> value.append(tags.text)
                    "f" -> formula.append(tags.text)
                }
            }
        }
        finishCell()
        finishRow()

        val usedColumns = (rows.flatMap { row -> row.cells.map { it.column } } + columnWidths.keys).distinct().sorted()
        val columns = usedColumns.map { index ->
            XlsxColumn(index, columnWidths[index] ?: DEFAULT_COLUMN_WIDTH_PT)
        }
        return XlsxSheet(name, columns, rows, merges, SheetSetup(page, landscape, fitToWidth))
    }

    private fun buildCell(
        column: Int,
        type: String,
        styleIndex: Int,
        rawValue: String,
        rawFormula: String,
        inlineText: String,
        shared: List<String>,
        styles: Styles,
        note: (String) -> Unit
    ): XlsxCell? {
        val xf = styles.cellXfs.getOrNull(styleIndex)
        val fontId = xf?.second ?: 0
        val numFmtId = xf?.first ?: 0
        val bold = styles.bold.getOrNull(fontId) ?: false
        val italic = styles.italic.getOrNull(fontId) ?: false
        val formatCode = styles.formats[numFmtId] ?: XlsxNumberFormat.builtinCode(numFmtId)

        fun show(text: String, align: XlsxAlign): XlsxCell =
            XlsxCell(column, text, align, bold, italic)

        return when (type) {
            "s" -> {
                val index = rawValue.trim().toIntOrNull()
                val text = index?.let { shared.getOrNull(it) } ?: ""
                show(text, XlsxAlign.START)
            }

            "inlineStr" -> show(inlineText, XlsxAlign.START)
            "str" -> {
                if (rawValue.isEmpty() && rawFormula.isNotEmpty()) {
                    note(XlsxNote.FORMULA_WITHOUT_CACHED_VALUE)
                    show("=$rawFormula", XlsxAlign.START)
                } else {
                    show(rawValue, XlsxAlign.START)
                }
            }

            "b" -> show(if (rawValue.trim() == "1") "TRUE" else "FALSE", XlsxAlign.CENTER)

            "e" -> {
                note(XlsxNote.ERROR_VALUE_SHOWN)
                show(rawValue, XlsxAlign.CENTER)
            }

            else -> {
                if (rawValue.isEmpty() && rawFormula.isNotEmpty()) {
                    // No cached result: the formula is what the file says, and it is shown as
                    // itself rather than evaluated or guessed.
                    note(XlsxNote.FORMULA_WITHOUT_CACHED_VALUE)
                    return show("=$rawFormula", XlsxAlign.START)
                }
                val number = rawValue.trim().toDoubleOrNull() ?: return null
                when (val shown = XlsxNumberFormat.apply(formatCode, number)) {
                    is XlsxNumberFormat.Outcome.Shown -> show(shown.text, XlsxAlign.END)
                    is XlsxNumberFormat.Outcome.Unsupported -> {
                        note(XlsxNote.NUMBER_FORMAT_NOT_SUPPORTED)
                        if (formatCode != null && shown.raw.isNotEmpty() && looksLikeDate(formatCode)) {
                            note(XlsxNote.DATE_SERIAL_OUT_OF_RANGE)
                        }
                        show(shown.raw, XlsxAlign.END)
                    }
                }
            }
        }
    }

    private fun looksLikeDate(code: String): Boolean =
        code.contains('y') || code.contains('d') || code.contains('m')

    /** `B3` to a zero-based column index. */
    private fun columnOf(reference: String?): Int? {
        if (reference.isNullOrEmpty()) return null
        var value = 0
        var letters = 0
        for (c in reference) {
            val upper = c.uppercaseChar()
            if (upper < 'A' || upper > 'Z') break
            value = value * 26 + (upper - 'A' + 1)
            letters++
        }
        return if (letters == 0) null else value - 1
    }

    private fun parseMerge(ref: String): XlsxMerge? {
        val parts = ref.split(':')
        if (parts.size != 2) return null
        val first = cellRef(parts[0]) ?: return null
        val last = cellRef(parts[1]) ?: return null
        return XlsxMerge(first.first, first.second, last.first, last.second)
    }

    private fun cellRef(reference: String): Pair<Int, Int>? {
        val column = columnOf(reference) ?: return null
        val digits = reference.dropWhile { it.isLetter() }
        val row = digits.toIntOrNull() ?: return null
        return (row - 1) to column
    }
}
