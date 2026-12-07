package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.DocumentReadResult
import com.mtolba.printerhubpro.printing.UNKNOWN_PAGE_SIZE

/**
 * Row 7.2: the document's own facts, in the shape the preview payload carries them as "documentFacts",
 * so the setup screen can intersect them with the printer's capabilities.
 *
 * Keys, and what null means (null is always "the reader could not tell", never false, 0 or empty):
 *  - readable: false when no read happened or it failed; every other fact is then null.
 *  - kind: the document kind name (PDF, IMAGE, TEXT...), null when no kind was named.
 *  - totalPages: Int, null when not counted.
 *  - pageSizes: list of standard size names the pages matched (e.g. "A4"), deduplicated, without the
 *    UNKNOWN token. null when the reader named no sizes at all (an image has no paper size; an
 *    unreadable file has none). An empty list is never sent.
 *  - pageSizesIncludeUnknown: true when at least one page matched no standard size; null when no sizes read.
 *  - colourNeed: true when a sampled page carries colour, false when sampled pages carry none, null when
 *    the reader did not sample colour. (The reader errs toward true.)
 *  - duplexRelevant: true when the document has more than one page, false when it has exactly one,
 *    null when the page count is unknown. (The reader's own flag is false for unknown; this keeps that
 *    from reading as "duplex changes nothing".)
 *  - blankPages: how many pages carry no ink, when the reader looked at every page and every render
 *    succeeded. null otherwise, because a count from a partial scan would understate the document.
 *    This is the number the setup screen offers for saving paper; 0 is a real answer, null is not.
 *  - pageOrientations: one entry per page, in page order, "portrait" or "landscape". A square page
 *    is "portrait" because nothing has to be rotated for it. null when any page went unmeasured,
 *    because a list with a hole in it would claim an orientation for a page nobody looked at. This is
 *    the fact the setup screen needs to say that a mixed-orientation document will come out sideways.
 *  - notes: human-readable limits from the reader; empty list when none.
 */
object DocumentFactsPayload {
    fun from(result: DocumentReadResult?, kind: String?): Map<String, Any?> {
        if (result == null) return unread(kind)
        val facts = result.facts
        val pages = facts.totalPages?.takeIf { it > 0 }
        val named = facts.pageSizes.filter { it.isNotBlank() }
        val known = named.filterNot { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) }.distinct()
        return mapOf(
            "readable" to (pages != null),
            "kind" to kind?.takeIf { it.isNotBlank() },
            "totalPages" to pages,
            "pageSizes" to known.takeIf { it.isNotEmpty() },
            "pageSizesIncludeUnknown" to if (named.isEmpty()) null else named.any { it.equals(UNKNOWN_PAGE_SIZE, ignoreCase = true) },
            // 32.2: measured by the reader for every page it sized, and dropped here until now, so the
            // screen could not tell a portrait document from one that is half landscape.
            "pageOrientations" to facts.pageOrientations?.takeIf { it.isNotEmpty() },
            "colourNeed" to result.colourNeed,
            "duplexRelevant" to pages?.let { it > 1 },
            "blankPages" to facts.blankPages,
            "notes" to result.notes
        )
    }

    private fun unread(kind: String?): Map<String, Any?> = mapOf(
        "readable" to false,
        "kind" to kind?.takeIf { it.isNotBlank() },
        "totalPages" to null,
        "pageSizes" to null,
        "pageSizesIncludeUnknown" to null,
        "pageOrientations" to null,
        "colourNeed" to null,
        "duplexRelevant" to null,
        "blankPages" to null,
        "notes" to emptyList<String>()
    )
}
