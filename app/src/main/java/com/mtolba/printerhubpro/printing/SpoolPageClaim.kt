package com.mtolba.printerhubpro.printing

import android.print.PageRange

/**
 * How many pages the system print dialog asked this app to print, or a plain statement that it did not say.
 *
 * The field is `PrintJobInfo.getPages()`, documented as "the included pages or null if not set". Three shapes
 * arrive here, and only one of them is a number:
 *  - `null`, or an empty array: the framework has not set the ranges. There is nothing to compare against, and
 *    a refusal built on a field that arrives empty loses a job and blames the person's document;
 *  - one range equal to [PageRange.ALL_PAGES]: the person printed the whole document. That says "all of it",
 *    not how many, so the spool's own count is the only number there is and there is nothing to disagree with;
 *  - concrete ranges: the count they asked for is the number of pages those ranges name.
 *
 * Ranges that add up past any plausible document are not a count this app will invent: the answer is [Unknown]
 * and the road records that it could not check. Guessing here would refuse a real document on the strength of a
 * malformed field. A range that ends before it starts cannot reach this object at all - `PageRange`'s constructor
 * refuses it - so there is nothing to check for it here.
 *
 * This is pure on purpose - `android.print.PageRange` is a plain value type, not a print-service class - so the
 * decision table can be driven on a JVM, which the framework callback that consumes it cannot be.
 */
object SpoolPageClaim {

    /** What the dialog said about pages. */
    sealed class Claim {
        /** The ranges name this many pages. */
        class Named(val pages: Int) : Claim()

        /** The person asked for the whole document: the spool's own count is the claim. */
        object Everything : Claim()

        /** The framework set nothing usable, so no page-count question can be asked about this job. */
        object Unknown : Claim()
    }

    /** Above this, the ranges are not describing a document a person could have picked. */
    const val MAX_PLAUSIBLE_PAGES = 10_000

    fun of(pages: Array<PageRange>?): Claim {
        if (pages == null || pages.isEmpty()) return Claim.Unknown
        if (pages.size == 1 &&
            pages[0].start == PageRange.ALL_PAGES.start &&
            pages[0].end == PageRange.ALL_PAGES.end
        ) {
            return Claim.Everything
        }
        // No check on start or end here, and none on the total being at least one: PageRange's own constructor
        // refuses an end before its start and a start below zero, so a range in this array already satisfies
        // 0 <= start <= end and names at least one page. A guard re-checking that could never fire, and a line
        // that reads like protection without being any is worse than no line at all. The type holds the
        // invariant; SpoolPageClaimTest pins the type, so if the framework ever loosens, that test fails and this
        // loop has to be given the check back.
        var total = 0L
        for (range in pages) {
            total += range.end.toLong() - range.start.toLong() + 1L
            if (total > MAX_PLAUSIBLE_PAGES) return Claim.Unknown
        }
        return Claim.Named(total.toInt())
    }
}

/**
 * What this road does with the two numbers: the pages the spool holds, and the pages the dialog asked for.
 *
 * The rule is [DocumentSendPolicy]'s, not a second one: only a document that holds FEWER pages than the claim
 * refuses the send, and it refuses with the policy's own sentence so the person reads one sentence about one
 * loss whichever road the job came in on. Everything else prints, and the row says what was and was not
 * checked.
 *
 * Split from the framework callback on purpose: `PrintJob` cannot be built or mocked into a JVM test, so the
 * decision lives where a test can drive it and the callback keeps a three-line switch.
 */
object SpoolPageGate {

    sealed class Decision {
        /** Do not print. [message] is the sentence the person reads. */
        class Refuse(val message: String) : Decision()

        /** Print, and write [code] on the job row once the row exists. */
        class Record(val code: String) : Decision()

        /** Print, and say nothing on the row: the file holds the pages the dialog asked for. */
        object Proceed : Decision()
    }

    fun decide(spoolPages: Int?, claim: SpoolPageClaim.Claim): Decision {
        // Unreadable is a warning and not a pass, and it comes first: a file this reader cannot count is not a
        // file it has confirmed, whatever the dialog asked for.
        if (spoolPages == null || spoolPages < 1) return Decision.Record(DocumentSendPolicy.CODE_UNREADABLE)
        return when (claim) {
            is SpoolPageClaim.Claim.Named ->
                if (spoolPages < claim.pages) {
                    Decision.Refuse(
                        DocumentSendPolicy.sentence(
                            DocumentIdentity.Check.PagesMissing(spoolPages, claim.pages)
                        )
                    )
                } else {
                    Decision.Proceed
                }
            SpoolPageClaim.Claim.Everything -> Decision.Proceed
            SpoolPageClaim.Claim.Unknown -> Decision.Record(DocumentSendPolicy.CODE_NOT_CHECKED)
        }
    }
}
