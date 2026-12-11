package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.util.PrintDocumentHelper

/**
 * The page-range refusal on the submit door, as a code the screens can word in their own language.
 *
 * It used to leave [PrintDocumentHelper.parsePageRange] as a bare `IllegalArgumentException` carrying an
 * Arabic sentence. Two doors read that result: the preview door (FlutterFrontendActivity.updatePageRange)
 * puts the sentence in `session.validationError` and the preview screen shows it, which is honest; the
 * submit door (resolveSelectionForSubmit) threw it, and a thrown sentence is not a code, so
 * [com.mtolba.printerhubpro.flutter.BridgeErrors.codeOf] answered GENERIC and the confirm screen worded a
 * job that was never sent as "The app could not confirm that this job was sent." That is the sentence this
 * type exists to replace, and it is replaced only for the refusal that reaches it: a page the document
 * does not have.
 *
 * The other three refusals [PrintDocumentHelper.parsePageRange] can return (malformed range, a page that is
 * not a number, nothing selected) still speak their sentence, and still fall through to the sentence path
 * below. They need the same treatment one at a time: a key here, a wording entry in the app's own table,
 * and a params map carrying whatever the sentence names.
 */
object PageRangeRefusal {

    /**
     * The range names a page the document does not have. Worded by the app's refusal table from two facts:
     * `pages` (how many pages the document has) and `requested` (the first page asked for that it does not
     * have).
     */
    const val OUT_OF_DOCUMENT = "PAGE_RANGE_OUT_OF_DOCUMENT"

    /**
     * The parse came back with no pages and no sentence, and the document's page count is not known
     * (pageCount <= 0). The range was never checked, so nothing here is the person's mistake: the sentence
     * says the app does not know how many pages there are, not that a page should have been selected.
     */
    const val DOCUMENT_PAGES_UNKNOWN = "PAGE_RANGE_DOCUMENT_PAGES_UNKNOWN"

    /**
     * The parse came back with no pages and no sentence, and the page count is known: the range named
     * nothing this document has (",," and the like). A different fact from the one above, and it is worded
     * with the count rather than as the person's mistake.
     */
    const val NAMES_NO_PAGE = "PAGE_RANGE_NAMES_NO_PAGE"

    /**
     * The facts [OUT_OF_DOCUMENT] is worded from. [requested] is the offending bound, not the last page of
     * the range: for "7-9" in a four-page document it is 7, because 7 is the first page that is not there.
     * A page below 1 is named as it was asked for, so the sentence can say what was typed.
     */
    fun paramsFor(pageCount: Int, start: Int, end: Int): Map<String, String> {
        val first = when {
            start < 1 -> start
            start > pageCount -> start
            else -> end
        }
        return mapOf(
            "pages" to pageCount.toString(),
            "requested" to first.toString()
        )
    }

    /**
     * Throws the refusal the parse result carries, in the shape the door needs: a code the screen words, or
     * the sentence the parse wrote when the refusal has no code yet.
     *
     * The literal is in the throw rather than only in [OUT_OF_DOCUMENT] because a lint reads keys out of the
     * source at the construction site, and a named constant there would be invisible to it.
     */
    fun throwIfRefused(result: PrintDocumentHelper.PageRangeParseResult, pageCount: Int) {
        // Decided by the parse's own code, BEFORE the sentence fallback below. The parse attaches a sentence to
        // the empty-range case as well ("لم يتم اختيار أي صفحات"), because the preview door shows that sentence -
        // so a check that waited until after `result.error` never ran, and the two refusals here could not fire
        // on the road that throws. The sentence stays where it is for the door that shows it; this door decides
        // first. "pageRange" is the job setting the validators name, spelled here rather than held in a
        // constant: a lint reads every `const val = "..."` in this file as a refusal key.
        when (result.code) {
            OUT_OF_DOCUMENT ->
                throw JobSettingsRefused("pageRange", "PAGE_RANGE_OUT_OF_DOCUMENT", result.params)
            // The count was never read, so nothing can be said about the range the person typed.
            DOCUMENT_PAGES_UNKNOWN ->
                throw JobSettingsRefused("pageRange", "PAGE_RANGE_DOCUMENT_PAGES_UNKNOWN")
            // The document was counted and the range named none of its pages.
            NAMES_NO_PAGE -> throw JobSettingsRefused(
                "pageRange",
                "PAGE_RANGE_NAMES_NO_PAGE",
                mapOf("pages" to pageCount.toString())
            )
        }
        // Everything else the parse can say is a sentence about the range itself: malformed, or a page that is
        // not a number. Those stay sentences, and this is the fallback it was always meant to be.
        result.error?.let { throw IllegalArgumentException(it) }
    }
}
