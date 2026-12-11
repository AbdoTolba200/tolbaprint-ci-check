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
 * Every refusal [PrintDocumentHelper.parsePageRange] can return carries a code now: a page the document does
 * not have, a range it cannot read, a part that is not a number, a range that names nothing, and a document
 * whose page count was never read. The parse still writes its sentence beside each code, because the preview
 * door shows that sentence in-line and must keep telling the person the truth; the submit door words the code
 * in the language on screen.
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
     * The range named nothing this document has (",," and the like) while the page count was known. A
     * different fact from the one above, and it is worded with the count rather than as the person's mistake.
     */
    const val NAMES_NO_PAGE = "PAGE_RANGE_NAMES_NO_PAGE"

    /**
     * The range could not be read at all: a part of it is not a page and not a page span ("1-", "a-b"). No
     * params: there is nothing true to name beyond the shape the sentence shows.
     */
    const val FORMAT_INVALID = "PAGE_RANGE_FORMAT_INVALID"

    /**
     * One part of the range is not a number at all ("1,foo"). Worded with the part the person typed, so the
     * sentence names what it could not read instead of pointing at the whole field.
     */
    const val PAGE_NOT_A_NUMBER = "PAGE_RANGE_PAGE_NOT_A_NUMBER"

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

    /** The one fact [PAGE_NOT_A_NUMBER] is worded from: the part of the range that is not a number. */
    fun paramsForPart(part: String): Map<String, String> = mapOf("value" to part)

    /**
     * Throws the refusal the parse result carries, in the shape the door needs: a code the screen words, or
     * the sentence the parse wrote when the refusal has no code yet.
     *
     * The literal is in the throw rather than only in [OUT_OF_DOCUMENT] because a lint reads keys out of the
     * source at the construction site, and a named constant there would be invisible to it.
     */
    fun throwIfRefused(result: PrintDocumentHelper.PageRangeParseResult) {
        // Every refusal the parse can return carries a code now, so this is a mapping and not a decision.
        // "pageRange" is the job setting the validators name, spelled here rather than held in a constant: a
        // lint reads every `const val = "..."` in this file as a refusal key.
        when (result.code) {
            OUT_OF_DOCUMENT -> throw JobSettingsRefused("pageRange", "PAGE_RANGE_OUT_OF_DOCUMENT", result.params)
            FORMAT_INVALID -> throw JobSettingsRefused("pageRange", "PAGE_RANGE_FORMAT_INVALID")
            PAGE_NOT_A_NUMBER -> throw JobSettingsRefused("pageRange", "PAGE_RANGE_PAGE_NOT_A_NUMBER", result.params)
            NAMES_NO_PAGE -> throw JobSettingsRefused("pageRange", "PAGE_RANGE_NAMES_NO_PAGE", result.params)
            DOCUMENT_PAGES_UNKNOWN -> throw JobSettingsRefused("pageRange", "PAGE_RANGE_DOCUMENT_PAGES_UNKNOWN")
        }
        // A refusal that arrives with no code is still a refusal. Nothing in the parse answers that way today,
        // and the line stays because passing it would send the job: the failure mode of a missing code is a
        // document on the paper, and the failure mode of this line is a sentence in the wrong language.
        result.error?.let { throw IllegalArgumentException(it) }
    }
}
