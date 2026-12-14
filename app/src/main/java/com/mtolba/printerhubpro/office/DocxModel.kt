package com.mtolba.printerhubpro.office

/**
 * What a DOCX reader can say about a document, and what it has to admit it could not say.
 *
 * [DocxNote] is not a log line. Every note is a fact the reader could not honour, and the plan
 * carries the notes to the screen so a printout never looks like it preserved something it
 * dropped. The codes are stable strings, the same way the rest of this app names a refusal.
 */
data class DocxNote(val code: String, val detail: String) {
    companion object {
        const val IMAGE_NOT_DRAWN = "DOCX_IMAGE_NOT_DRAWN"
        const val TEXT_BOX_FLATTENED = "DOCX_TEXT_BOX_FLATTENED"
        const val FOOTNOTE_NOT_RENDERED = "DOCX_FOOTNOTE_NOT_RENDERED"
        const val STYLE_NOT_RESOLVED = "DOCX_STYLE_NOT_RESOLVED"
        const val RUN_FORMATTING_NOT_RENDERED = "DOCX_RUN_FORMATTING_NOT_RENDERED"
        const val NESTED_TABLE_FLATTENED = "DOCX_NESTED_TABLE_FLATTENED"
        const val VERTICAL_MERGE_HEIGHT_NOT_SPANNED = "DOCX_VERTICAL_MERGE_HEIGHT_NOT_SPANNED"
        const val SECOND_SECTION_IGNORED = "DOCX_SECOND_SECTION_IGNORED"

        /** Added by the layout, not the reader: a difference the plan itself introduces. */
        const val ALIGN_JUSTIFY_AS_START = "DOCX_ALIGN_JUSTIFY_AS_START"
        const val TABLE_WITHOUT_GRID_SPLIT_EVENLY = "DOCX_TABLE_WITHOUT_GRID_SPLIT_EVENLY"
    }
}

/**
 * The page a document asks for, in points. Word states it in twentieths of a point, and the
 * reader converts once, here, so nothing downstream has to remember the unit.
 */
data class PageGeometry(
    val widthPt: Float,
    val heightPt: Float,
    val marginLeftPt: Float,
    val marginTopPt: Float,
    val marginRightPt: Float,
    val marginBottomPt: Float
) {
    val textWidthPt: Float get() = widthPt - marginLeftPt - marginRightPt
    val textHeightPt: Float get() = heightPt - marginTopPt - marginBottomPt

    companion object {
        /** A4 with one-inch margins: what a document that never states its page gets. */
        val A4 = PageGeometry(595f, 842f, 72f, 72f, 72f, 72f)
    }
}

enum class DocxAlign { START, CENTER, END, JUSTIFY }

enum class DocxMerge { NONE, RESTART, CONTINUE }

/** A run of text with the three properties this slice renders. Everything else is a note. */
data class DocxRun(
    val text: String,
    val bold: Boolean,
    val italic: Boolean,
    val sizePt: Float
)

sealed interface DocxBlock {
    data class Paragraph(
        val runs: List<DocxRun>,
        val align: DocxAlign,
        val breakBefore: Boolean
    ) : DocxBlock

    data class Table(
        val rows: List<DocxRow>,
        /** The declared column widths, in points, in document order. */
        val gridPt: List<Float>,
        /** How many of the first rows are marked to repeat on every page. */
        val headerRows: Int
    ) : DocxBlock
}

data class DocxRow(val cells: List<DocxCell>, val header: Boolean)

data class DocxCell(
    val blocks: List<DocxBlock>,
    val colSpan: Int,
    val merge: DocxMerge
)

data class DocxDocument(
    val page: PageGeometry,
    val blocks: List<DocxBlock>,
    val notes: List<DocxNote>
)

/** Why a document could not be read at all. Never conflated with a document that has no text. */
data class DocxRefusal(val code: String, val detail: String) {
    companion object {
        const val NOT_A_PACKAGE = "DOCX_NOT_A_PACKAGE"
        const val NO_DOCUMENT_PART = "DOCX_NO_DOCUMENT_PART"
        const val NO_BODY = "DOCX_NO_BODY"
        const val NO_READABLE_TEXT = "DOCX_NO_READABLE_TEXT"

        /** The part is not well formed: truncated, or closed by a tag that does not match. */
        const val MALFORMED = "DOCX_MALFORMED"
    }
}

sealed class DocxRead {
    data class Ok(val document: DocxDocument) : DocxRead()
    data class Refused(val refusal: DocxRefusal) : DocxRead()
}
