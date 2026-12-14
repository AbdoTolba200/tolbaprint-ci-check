package com.mtolba.printerhubpro.office

/**
 * What an XLSX reader can say about a workbook, and what it has to admit it could not say.
 *
 * The same rule as the DOCX side: a note is a fact the renderer could not honour, carried all the
 * way to the screen, so a printed sheet never looks like it preserved something it dropped. Two
 * notes matter more than the rest and both have negative controls in the tests:
 * [NUMBER_FORMAT_NOT_SUPPORTED] and [FORMULA_WITHOUT_CACHED_VALUE]. Neither is allowed to become a
 * guessed number.
 */
data class XlsxNote(val code: String, val detail: String) {
    companion object {
        const val NUMBER_FORMAT_NOT_SUPPORTED = "XLSX_NUMBER_FORMAT_NOT_SUPPORTED"
        const val FORMULA_WITHOUT_CACHED_VALUE = "XLSX_FORMULA_WITHOUT_CACHED_VALUE"
        const val DATE_SERIAL_OUT_OF_RANGE = "XLSX_DATE_SERIAL_OUT_OF_RANGE"
        const val CELL_TEXT_CLIPPED = "XLSX_CELL_TEXT_CLIPPED"
        const val RICH_TEXT_FLATTENED = "XLSX_RICH_TEXT_FLATTENED"
        const val SHEET_NOT_READ = "XLSX_SHEET_NOT_READ"
        const val PRINT_TITLES_NOT_REPEATED = "XLSX_PRINT_TITLES_NOT_REPEATED"
        const val FIT_TO_PAGE_NOT_APPLIED = "XLSX_FIT_TO_PAGE_NOT_APPLIED"
        const val ERROR_VALUE_SHOWN = "XLSX_ERROR_VALUE_SHOWN"
        const val ROW_LIMIT_REACHED = "XLSX_ROW_LIMIT_REACHED"
    }
}

/** Numbers sit at the end of a cell and text at the start, which is what a reader expects of a sheet. */
enum class XlsxAlign { START, CENTER, END }

data class XlsxColumn(val index: Int, val widthPt: Float)

data class XlsxCell(
    /** Zero-based column index. */
    val column: Int,
    /** What the cell shows, already formatted. Never a guessed number: see the notes. */
    val text: String,
    val align: XlsxAlign,
    val bold: Boolean,
    val italic: Boolean
)

data class XlsxRow(
    /** Zero-based row index. */
    val index: Int,
    val heightPt: Float,
    val cells: List<XlsxCell>
)

data class XlsxMerge(
    val firstRow: Int,
    val firstColumn: Int,
    val lastRow: Int,
    val lastColumn: Int
)

data class SheetSetup(
    val page: PageGeometry,
    val landscape: Boolean,
    val fitToWidth: Boolean
) {
    /** The page as the sheet asks for it: landscape swaps the two sides. */
    val pageForPrint: PageGeometry
        get() = if (!landscape) page else page.copy(widthPt = page.heightPt, heightPt = page.widthPt)
}

data class XlsxSheet(
    val name: String,
    val columns: List<XlsxColumn>,
    val rows: List<XlsxRow>,
    val merges: List<XlsxMerge>,
    val setup: SheetSetup
)

data class XlsxWorkbook(val sheets: List<XlsxSheet>, val notes: List<XlsxNote>)

data class XlsxRefusal(val code: String, val detail: String) {
    companion object {
        const val NOT_A_PACKAGE = "XLSX_NOT_A_PACKAGE"
        const val NO_WORKBOOK_PART = "XLSX_NO_WORKBOOK_PART"
        const val NO_SHEETS = "XLSX_NO_SHEETS"
        const val NO_CELL_TEXT = "XLSX_NO_CELL_TEXT"

        /** The part is not well formed: truncated, or closed by a tag that does not match. */
        const val MALFORMED = "XLSX_MALFORMED"
    }
}

sealed class XlsxRead {
    data class Ok(val workbook: XlsxWorkbook) : XlsxRead()
    data class Refused(val refusal: XlsxRefusal) : XlsxRead()
}

/** A sheet laid out: the same page types the DOCX side uses, plus this side's notes. */
data class XlsxPagePlan(val pages: List<PlannedPage>, val notes: List<XlsxNote>) {
    fun lines(): List<PlannedLine> = pages.flatMap { it.lines }
}
