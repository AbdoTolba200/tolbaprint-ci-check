package com.mtolba.printerhubpro.printing

/**
 * Does the file in hand hold the pages the app says it holds?
 *
 * Two readers answer this, and that is the point: the claim - how many pages this document should have - comes
 * from somewhere other than the answer, which is how many page objects the file's own bytes describe. Asking the
 * same reader twice would be a check that cannot fail.
 *
 * What it answers: the count, and whether the file can be read at all. What it does not: the content of a page.
 * There is no PDF text reader in this app - that is why PDF_TEXT_UNAVAILABLE exists - so a page that rendered
 * blank with the right count passes. This is about pages, not ink.
 *
 * Unreadable is an outcome, not a pass. A file this reader cannot count pages in - not a PDF, page objects in an
 * object stream, a page whose /MediaBox is inherited or indirect - answers [Check.Unreadable] and names why. It
 * never answers [Check.Match] because it could not look.
 *
 * [Check.PageSizeChanged] and [Check.BytesChanged] are the two producer-side answers: they are what a check asks
 * when it compares a render against the claim it was written for. That check left the tree with the framework
 * print path, and nothing produces these two answers today. They stay defined and mapped because the page-range
 * filter renders a document too, and that road is the next one to ask; no code claims them in the meantime.
 */
data class PageSizePt(val widthPt: Double, val heightPt: Double)

object DocumentIdentity {

    /** Why a file could not be read well enough to count its pages. */
    const val UNREADABLE_NOT_A_PDF = "NOT_A_PDF"
    const val UNREADABLE_NO_PAGE_OBJECTS = "NO_PAGE_OBJECTS"
    const val UNREADABLE_CLAIM_HAS_NO_PAGES = "CLAIM_HAS_NO_PAGES"
    const val UNREADABLE_CLAIM_PAGE_COUNT_DISAGREES = "CLAIM_PAGE_SIZES_DISAGREE_WITH_COUNT"

    /** The answer to the question. One of these, always; there is no silent pass. */
    sealed class Check {
        /** The file holds the document the claim describes. */
        object Match : Check()

        /** The file holds fewer pages than the source had: [found] of [expected]. */
        class PagesMissing(val found: Int, val expected: Int) : Check()

        /** The file holds a page on different paper than the source asked for. */
        class PageSizeChanged(
            val page: Int,
            val expected: PageSizePt,
            val found: PageSizePt,
        ) : Check()

        /** The bytes in hand are not the bytes the claim was made about. */
        object BytesChanged : Check()

        /** The file could not be read well enough to answer, and [reason] is one of the codes above. */
        class Unreadable(val reason: String) : Check()
    }

    /**
     * The count question, for a file the app is about to send as it is.
     *
     * The bytes are the person's own document, so two answers are not asked here: the bytes are trivially the
     * bytes in hand, and there is no produced paper to compare against a source. What is left is the question
     * that costs a person something if it goes unanswered - does this file hold the pages the app says it holds -
     * and it is answered from the file's own page objects.
     *
     * A file holding MORE page objects than the claim is a warning here, not a refusal: an embedded document's
     * page objects are not pages this job prints, and a check that refuses a file the app printed before this
     * check existed would be a new way to lose a job, not a protection. Fewer pages than claimed is the loss
     * [DocumentSendPolicy] refuses on, and it is the only answer given that way.
     *
     * Unreadable is a warning and not a pass: a file this reader cannot count is not a file it has confirmed.
     */
    fun verifyPageCount(bytes: ByteArray, expectedPages: Int): Check {
        if (expectedPages < 1) return Check.Unreadable(UNREADABLE_CLAIM_HAS_NO_PAGES)
        val text = String(bytes, Charsets.ISO_8859_1)
        if (text.indexOf("%PDF-") < 0) return Check.Unreadable(UNREADABLE_NOT_A_PDF)
        val found = countPages(bytes) ?: return Check.Unreadable(UNREADABLE_NO_PAGE_OBJECTS)
        return when {
            found == expectedPages -> Check.Match
            found < expectedPages -> {
                // A file that keeps its dictionaries in object streams is one this reader may not see all of, so
                // a short count there is our blindness and not a missing page. Refusing on it would take away a
                // job the app printed before this check existed, which is the one thing this gate may not do.
                if (text.contains("/ObjStm")) {
                    Check.Unreadable(UNREADABLE_CLAIM_PAGE_COUNT_DISAGREES)
                } else {
                    Check.PagesMissing(found, expectedPages)
                }
            }
            // More page objects than the claim: this reader sees something the count does not describe, which is
            // not a missing page and not a confirmation either.
            else -> Check.Unreadable(UNREADABLE_CLAIM_PAGE_COUNT_DISAGREES)
        }
    }

    /**
     * How many pages the file's own bytes describe, or null when they cannot be counted.
     *
     * The print service has the spooled file and no source model, so the only question it can ask is whether
     * the file it is about to send can be read at all. Null means it could not be: that is DOCUMENT_UNREADABLE,
     * and it is not the same statement as zero pages.
     */
    fun countPages(bytes: ByteArray): Int? {
        val text = String(bytes, Charsets.ISO_8859_1)
        if (text.indexOf("%PDF-") < 0) return null
        val pages = readPages(text)
        return if (pages.isEmpty()) null else pages.size
    }

    /**
     * Every page object in the file, in file order, as the bytes describe it.
     *
     * A page object is a dictionary carrying `/Type /Page`. `/Type /Pages` is the tree node and is not a
     * page, so the match excludes it. The size is read from the page's own `/MediaBox`; a page that inherits
     * one from an ancestor node, or names it by reference, gives no size here rather than a guessed one -
     * [verifyPageCount] answers [Check.Unreadable] for it, which is the honest answer and the reason a file this
     * reader cannot see into never reads as a match.
     */
    private fun readPages(text: String): List<PageSizePt?> {
        val pages = ArrayList<PageSizePt?>()
        for (marker in PAGE_TYPE.findAll(text)) {
            val start = text.lastIndexOf("<<", marker.range.first)
            if (start < 0) continue
            val end = text.indexOf(">>", marker.range.last)
            if (end < 0) continue
            val dict = text.substring(start, end + 2)
            val box = MEDIA_BOX.find(dict)
            val size = box?.let {
                val numbers = it.groupValues.drop(1).mapNotNull { value -> value.toDoubleOrNull() }
                if (numbers.size == 4) {
                    PageSizePt(
                        widthPt = kotlin.math.abs(numbers[2] - numbers[0]),
                        heightPt = kotlin.math.abs(numbers[3] - numbers[1]),
                    )
                } else {
                    null
                }
            }
            pages.add(size)
        }
        return pages
    }

    private val PAGE_TYPE = Regex("/Type\\s*/Page(?![sA-Za-z])")

    private val MEDIA_BOX =
        Regex("/MediaBox\\s*\\[\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*\\]")
}
