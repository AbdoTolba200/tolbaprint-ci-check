package com.mtolba.printerhubpro.printing

/**
 * What to do with a [DocumentIdentity.Check]. This is a separate decision from the check on purpose, and the
 * two must not collapse into one: the check says what the file is, this says whether the app prints anyway.
 *
 * The rule, and the reasoning behind it: a verifier that is wrong must not stop the app printing, and the one
 * outcome where printing anyway costs something the person cannot get back is a page that never reaches the
 * paper. So a missing page refuses the send; everything else prints with a warning the person can see. An A4
 * page rendered as Letter is still a page they can read and re-run; three pages out of four is paper already
 * spent.
 *
 * Unreadable is a warning and not an all-clear: the sentence a person reads for it is "this PDF could not be
 * read well enough to count its pages, and it printed anyway", never "no problems found". A person reading it
 * as an all-clear would be worse off than if the app had never checked.
 */
object DocumentSendPolicy {

    sealed class Decision {
        /** Nothing to say: the file holds what the claim describes. */
        object Proceed : Decision()

        /** Print, and show [code] to the person: something differs that they can live with. */
        class Warn(val code: String) : Decision()

        /** Do not print, and say [code]: what would come out is less than what was asked for. */
        class Refuse(val code: String) : Decision()
    }

    const val CODE_PAGES_MISSING = "DOCUMENT_PAGES_MISSING"
    const val CODE_PAGE_SIZE_CHANGED = "DOCUMENT_PAGE_SIZE_CHANGED"
    const val CODE_BYTES_CHANGED = "DOCUMENT_BYTES_CHANGED"
    const val CODE_UNREADABLE = "DOCUMENT_UNREADABLE"

    /**
     * Recorded, never refused: this road had no page claim to compare against, so nothing was checked. It is
     * published here, beside the four codes a check can produce, because the app's own wording table carries a
     * sentence for it and a test reads this file for the codes the host can send. A code the table words and
     * this list omits is a sentence that can never be reached, and a code this list publishes and the table
     * omits is a token on a row.
     */
    const val CODE_NOT_CHECKED = "DOCUMENT_NOT_CHECKED"

    fun decide(check: DocumentIdentity.Check): Decision = when (check) {
        is DocumentIdentity.Check.Match -> Decision.Proceed
        is DocumentIdentity.Check.PagesMissing -> Decision.Refuse(CODE_PAGES_MISSING)
        is DocumentIdentity.Check.PageSizeChanged -> Decision.Warn(CODE_PAGE_SIZE_CHANGED)
        is DocumentIdentity.Check.BytesChanged -> Decision.Warn(CODE_BYTES_CHANGED)
        is DocumentIdentity.Check.Unreadable -> Decision.Warn(CODE_UNREADABLE)
    }

    /**
     * What a person reads when the decision is [Decision.Refuse], in the device's language.
     *
     * Only [DocumentIdentity.Check.PagesMissing] refuses, so this is that one sentence plus a sentence for the
     * case that should not happen. The numbers are wrapped in isolates so an Arabic line keeps them on the right
     * side of the sentence, the same reason the Flutter side isolates a value.
     *
     * It lived on the framework adapter until the refusal moved to the road a job actually takes: the adapter's
     * onWrite was its only caller, and onWrite is reached by nothing, so the sentence was written for a person
     * who could never see it. It is here now because the decision it words is here.
     *
     * MARKED FOR NATIVE REVIEW, like the app's other Arabic: it is not final copy.
     */
    fun sentence(check: DocumentIdentity.Check): String {
        val arabic = java.util.Locale.getDefault().language == "ar"
        val missing = check as? DocumentIdentity.Check.PagesMissing
        if (missing == null) {
            return if (arabic) {
                "لم يُطبع شيء: تعذّر على التطبيق التحقق من المستند الذي جُهّز."
            } else {
                "Nothing was printed: the app could not check the document it prepared."
            }
        }
        val found = "\u2068${missing.found}\u2069"
        val expected = "\u2068${missing.expected}\u2069"
        return if (arabic) {
            "لم يُطبع شيء: جُهّزت $found من $expected صفحات من هذا المستند."
        } else {
            "Nothing was printed: the app prepared $found of $expected pages of this document."
        }
    }

    /** A log sentence for an identity outcome. Logs only: a screen words the code, never this. */
    fun describe(check: DocumentIdentity.Check): String = when (check) {
        is DocumentIdentity.Check.Match -> "the file holds the document"
        is DocumentIdentity.Check.PagesMissing -> "the file holds ${check.found} of ${check.expected} pages"
        is DocumentIdentity.Check.PageSizeChanged ->
            "page ${check.page} is ${check.found.widthPt}x${check.found.heightPt}pt, the source asked for " +
                "${check.expected.widthPt}x${check.expected.heightPt}pt"
        is DocumentIdentity.Check.BytesChanged -> "the bytes are not the ones produced"
        is DocumentIdentity.Check.Unreadable -> "the file could not be read: ${check.reason}"
    }
}
