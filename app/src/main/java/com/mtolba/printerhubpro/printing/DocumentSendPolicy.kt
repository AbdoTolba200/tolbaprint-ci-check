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

    fun decide(check: DocumentIdentity.Check): Decision = when (check) {
        is DocumentIdentity.Check.Match -> Decision.Proceed
        is DocumentIdentity.Check.PagesMissing -> Decision.Refuse(CODE_PAGES_MISSING)
        is DocumentIdentity.Check.PageSizeChanged -> Decision.Warn(CODE_PAGE_SIZE_CHANGED)
        is DocumentIdentity.Check.BytesChanged -> Decision.Warn(CODE_BYTES_CHANGED)
        is DocumentIdentity.Check.Unreadable -> Decision.Warn(CODE_UNREADABLE)
    }
}
