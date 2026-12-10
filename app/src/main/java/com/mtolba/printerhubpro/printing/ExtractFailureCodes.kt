package com.mtolba.printerhubpro.printing

/**
 * Row 8.53: the codes an extractor failure travels with.
 *
 * The extractors used to hand back a sentence - Arabic, composed inside DocxTextExtractor, sometimes with
 * a caught exception's own message spliced into the middle of it - and OfficePrintPlan put that sentence
 * into the refusal it built. A sentence composed at its source cannot be translated anywhere after it:
 * whatever the screen says around it, the middle of the sentence stays Arabic in an English card.
 *
 * Each failure now has a code here, and the code travels as the "why" parameter of OFFICE_NOTE_NO_TEXT
 * beside the "ext" parameter that already named the format. The sentence is the screen's: it words the
 * code in the reader's language (office_note_text.dart), and a code it has not been taught says that the
 * reader did not say why rather than printing the token.
 *
 * Two rules hold these values:
 *  * they are identifiers, not prose: upper case, no spaces, no Arabic, and they never carry the file type
 *    or any text from an exception - a message spliced in here would be a sentence again, in a place
 *    nobody can translate it.
 *  * one code per failure a person can be told apart from the others, so the sentence the screen builds
 *    can say which one it was.
 *
 * The extractors keep their own sentences as well ([DocumentTextExtractor.TextResult.reason]): a log and a
 * host-side refusal raised before a screen asked still read them. What changed is that the reason a screen
 * is handed is a code.
 */
object ExtractFailureCodes {
    /** Nothing was in the bytes at all. */
    const val EMPTY_FILE = "EMPTY_FILE"

    /** The DOCX container could not be opened as a zip. */
    const val DOCX_CONTAINER_UNREADABLE = "DOCX_CONTAINER_UNREADABLE"

    /** The zip opened but holds no word/document.xml. */
    const val DOCX_NO_DOCUMENT_XML = "DOCX_NO_DOCUMENT_XML"

    /** word/document.xml was there and could not be parsed. */
    const val DOCX_BODY_UNREADABLE = "DOCX_BODY_UNREADABLE"

    /** The document parsed and carries no printable text (pictures only, for instance). */
    const val DOCX_NO_PRINTABLE_TEXT = "DOCX_NO_PRINTABLE_TEXT"

    /** A Word file whose text this app does not claim to read (a legacy .doc). */
    const val WORD_TEXT_UNREADABLE = "WORD_TEXT_UNREADABLE"

    /** A sheet with no cell text. */
    const val SHEET_NO_TEXT = "SHEET_NO_TEXT"

    /** A deck with no slide text. */
    const val SLIDES_NO_TEXT = "SLIDES_NO_TEXT"

    /** An OpenDocument file with no paragraph text. */
    const val OPENDOCUMENT_NO_TEXT = "OPENDOCUMENT_NO_TEXT"

    /** An EPUB with no readable chapter text. */
    const val EPUB_NO_TEXT = "EPUB_NO_TEXT"

    /** An RTF file whose text came out blank. */
    const val RTF_NO_TEXT = "RTF_NO_TEXT"

    /** An HTML page with no text outside its markup. */
    const val PAGE_NO_TEXT = "PAGE_NO_TEXT"

    /** An SVG with no text labels. */
    const val SVG_NO_TEXT = "SVG_NO_TEXT"

    /** A zip with no entries to list. */
    const val ARCHIVE_EMPTY = "ARCHIVE_EMPTY"

    /** Bytes this app could read nothing printable out of. */
    const val NO_PRINTABLE_TEXT = "NO_PRINTABLE_TEXT"

    /** A PDF: this app has no reader for a PDF's text and does not claim the file's bytes as its text. */
    const val PDF_TEXT_UNAVAILABLE = "PDF_TEXT_UNAVAILABLE"

    /** A picture - an image, HEIC or TIFF: there is no text in it for this app to read. */
    const val IMAGE_TEXT_UNAVAILABLE = "IMAGE_TEXT_UNAVAILABLE"

    /** The source could not be opened at all, before any format reader saw it. */
    const val SOURCE_UNREADABLE = "SOURCE_UNREADABLE"

    /** The source is over the cap this app reads text from, so its text was never attempted. */
    const val SOURCE_TOO_LARGE_FOR_TEXT = "SOURCE_TOO_LARGE_FOR_TEXT"

    /**
     * Every code above. A test reads this set, so a new failure cannot be added without a code and a
     * sentence for it, and the screen cannot be handed a code this table never learned.
     */
    val all: Set<String> = setOf(
        EMPTY_FILE,
        DOCX_CONTAINER_UNREADABLE,
        DOCX_NO_DOCUMENT_XML,
        DOCX_BODY_UNREADABLE,
        DOCX_NO_PRINTABLE_TEXT,
        WORD_TEXT_UNREADABLE,
        SHEET_NO_TEXT,
        SLIDES_NO_TEXT,
        OPENDOCUMENT_NO_TEXT,
        EPUB_NO_TEXT,
        RTF_NO_TEXT,
        PAGE_NO_TEXT,
        SVG_NO_TEXT,
        ARCHIVE_EMPTY,
        NO_PRINTABLE_TEXT,
        PDF_TEXT_UNAVAILABLE,
        IMAGE_TEXT_UNAVAILABLE,
        SOURCE_UNREADABLE,
        SOURCE_TOO_LARGE_FOR_TEXT
    )
}
