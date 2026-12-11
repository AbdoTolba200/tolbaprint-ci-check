package com.mtolba.printerhubpro.printing

/**
 * Does the file that came out of a render still hold the document the render was asked for?
 *
 * Nothing in the app asked this before. The bytes a person's document became were compared to nothing on
 * the way to the printer: the submission's document hash was built from the file's name, mime type, size
 * and uri (PrinterRepository), which is the same statement about the same document whether or not a page
 * survived the render, and the bytes themselves were hashed only after a send had already succeeded.
 *
 * What this checks, in order, and why in this order:
 *  1. the bytes are still the bytes the claim was made about ([ProducedDocument.bytesSha1], length). Cheapest
 *     to answer, and a file that changed in transit is not a page-count question;
 *  2. the file's own page objects say what the claim says about the source: the same number of pages, and
 *     the same paper on each - where the claim speaks about paper at all. A claim with no sizes is a claim
 *     about the count alone (see [verify]), and the count is still checked. This is the part a render can get wrong - a page dropped, a document
 *     re-encoded at another size - and it is the part that cannot be answered by asking the writer, only by
 *     reading the file.
 *
 * What it does not check, and no test here may claim otherwise: the content of a page. There is no PDF text
 * reader in this app - that is why PDF_TEXT_UNAVAILABLE exists - so a page that rendered blank with the
 * right count and the right paper passes this check. This is about pages, paper and bytes, not ink.
 *
 * Unreadable is an outcome, not a pass. A file this reader cannot count pages in - not a PDF, page objects
 * in an object stream, a page whose /MediaBox is inherited or indirect - answers [Check.Unreadable] and
 * names why. It never answers [Check.Match] because it could not look.
 */
object DocumentIdentity {

    /** Why a file could not be read well enough to count its pages. */
    const val UNREADABLE_NOT_A_PDF = "NOT_A_PDF"
    const val UNREADABLE_NO_PAGE_OBJECTS = "NO_PAGE_OBJECTS"
    const val UNREADABLE_PAGE_SIZE_NOT_IN_PAGE = "PAGE_SIZE_NOT_IN_PAGE"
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

    /** A page as the file's own bytes describe it. A null size means the page did not say. */
    private data class PageFact(val size: PageSizePt?)

    fun verify(produced: ByteArray, claim: ProducedDocument): Check {
        if (claim.sourcePages < 1) {
            return Check.Unreadable(UNREADABLE_CLAIM_HAS_NO_PAGES)
        }
        // An empty size list is a claim about the count alone: a producer that handed over the source's own page
        // objects has nothing independent to say about the paper, and a size it invented there would be a check
        // that cannot fail. Any other length is one size for every page, or one per page.
        if (claim.pageSizesPt.size != 0 && claim.pageSizesPt.size != 1 &&
            claim.pageSizesPt.size != claim.sourcePages
        ) {
            return Check.Unreadable(UNREADABLE_CLAIM_PAGE_COUNT_DISAGREES)
        }
        if (produced.size.toLong() != claim.bytesLength) return Check.BytesChanged
        if (ProducedDocument.sha1Hex(produced) != claim.bytesSha1) return Check.BytesChanged

        val text = String(produced, Charsets.ISO_8859_1)
        // A header somewhere in the file rather than at byte 0: some writers put junk before it, and
        // PdfPageRotator reads the same way. A file with no header at all is not a document.
        if (text.indexOf("%PDF-") < 0) return Check.Unreadable(UNREADABLE_NOT_A_PDF)
        val pages = readPages(text)
        if (pages.isEmpty()) return Check.Unreadable(UNREADABLE_NO_PAGE_OBJECTS)
        if (pages.size != claim.sourcePages) return Check.PagesMissing(pages.size, claim.sourcePages)

        if (claim.pageSizesPt.isNotEmpty()) {
            pages.forEachIndexed { index, page ->
                val found = page.size ?: return Check.Unreadable(UNREADABLE_PAGE_SIZE_NOT_IN_PAGE)
                val expected = if (claim.pageSizesPt.size == 1) claim.pageSizesPt[0] else claim.pageSizesPt[index]
                if (!expected.isSamePaperAs(found)) {
                    return Check.PageSizeChanged(index + 1, expected, found)
                }
            }
        }
        return Check.Match
    }

    /**
     * The same question [verify] asks, for a file the app is about to send as it is.
     *
     * On the direct path nothing sits between the source and the bytes, so two of verify's answers cannot happen
     * there and are not asked: the bytes are trivially the bytes the claim was made about, and there is no
     * produced paper to compare against the source's. What is left is the question that costs a person something
     * if it goes unanswered - does this file hold the pages the app says it holds - and it is answered from the
     * file's own page objects, the same reading [verify] does.
     *
     * The one deliberate difference: a file holding MORE page objects than the claim is a warning here, not a
     * refusal. [verify] answers PagesMissing for any disagreement because it compares a render it commissioned
     * against the count it asked for, and it sees a file it wrote itself. Here the bytes are the person's own
     * document: an embedded document's page objects are not pages this job prints, and a check that refuses a
     * file the app printed before this check existed would be a new way to lose a job, not a protection. Fewer
     * pages than claimed is the loss [DocumentSendPolicy] refuses on, and it is the only answer given that way.
     *
     * Unreadable is a warning and not a pass, exactly as in [verify]: a file this reader cannot count is not a
     * file it has confirmed.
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
     * [verify] answers [Check.Unreadable] for it, which is the honest answer and the reason a file this
     * reader cannot see into never reads as a match.
     */
    private fun readPages(text: String): List<PageFact> {
        val pages = ArrayList<PageFact>()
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
            pages.add(PageFact(size))
        }
        return pages
    }

    private val PAGE_TYPE = Regex("/Type\\s*/Page(?![sA-Za-z])")

    private val MEDIA_BOX =
        Regex("/MediaBox\\s*\\[\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*\\]")
}
