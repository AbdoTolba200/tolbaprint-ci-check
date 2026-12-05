package com.mtolba.printerhubpro.faults.web

/** One row-group of a vendor's message table: the label the printer shows or prints, and what the page says to do. */
internal data class DocEntry(
    /** The message, error code or alert text exactly as the page prints it. */
    val label: String,
    /** Extra text that identifies the entry when the label is a description rather than a name (Zebra). */
    val labelDetail: String,
    val causes: List<DocCause>
)

internal data class DocCause(
    val cause: String?,
    val steps: List<String>,
    /** A relative link to the page that carries the steps, when the table only points at it (Canon support codes). */
    val followUpHref: String? = null
)

/**
 * Reads one vendor's documentation page into entries. Returns null when the page is not the table this parser was
 * written against (a block page, a login wall, changed markup): the caller reports DOC_UNREACHABLE and never guesses.
 * Parsers are written against real saved pages, see the fixtures under src/test/resources/faults/web.
 */
internal interface VendorDocParser {
    val vendor: String
    fun parse(html: String): List<DocEntry>?
}
