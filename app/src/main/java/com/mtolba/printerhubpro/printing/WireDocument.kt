package com.mtolba.printerhubpro.printing

/**
 * 8.55 / 8.25: what the bytes handed to a transport actually are, and where they came from.
 *
 * This used to be a bare `wireMime: String?` that only ever meant "a slide deck turned into pages", and the
 * job message it produced was written for slides alone. An Office document converted to PDF travels the same
 * way and is not a slide deck, so the transport is told which of the two it holds, and the sentence and the
 * recorded MIME are chosen from that rather than from one sentence doing two jobs.
 *
 * [pages] is null when the app cannot count the pages of what it is sending. It is never 0: zero is a claim
 * about a document with no pages, and no converter in this app produces one.
 */
data class WireDocument(
    val mime: String,
    val pages: Int?,
    val origin: Origin,
    val noteKey: String = "",
    val noteParams: Map<String, String> = emptyMap()
) {
    enum class Origin {
        /** 8.55: a slide deck, one page per slide. */
        SLIDES_PDF,

        /** 8.25: a DOCX/XLSX laid out and written as PDF because the printer would not take the file. */
        OFFICE_CONVERTED
    }
}
