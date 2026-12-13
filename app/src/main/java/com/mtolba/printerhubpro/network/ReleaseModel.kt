package com.mtolba.printerhubpro.network

/**
 * Spec 43.4: tell the user whether a job prints now or waits for release, and which fields are still required.
 * Pure. Inputs are what the user chose and what the printer declared; a capability the printer did not declare is
 * never assumed.
 */
object ReleaseModel {
    enum class Field { PIN, ACCOUNT_ID, ACCOUNTING_USER_ID }

    /**
     * 51.72: a description is a reason key, not a sentence. The screen words it in the language it is speaking
     * (flutter_ui/lib/src/models/release_words.dart); a sentence built here is written in one language and shown
     * on a screen that speaks another, which is how the release line came out English on an Arabic screen.
     *
     * The two facts a sentence needs travel beside the key: [Outcome.missing] names the fields still required and
     * [Outcome.holdUntil] the keyword to send, both already on the wire.
     */
    object Reason {
        const val NO_HELD_RELEASE_SUPPORT = "RELEASE_NO_HELD_RELEASE_SUPPORT"
        const val NEEDS_FIELDS = "RELEASE_NEEDS_FIELDS"
        const val PIN_UNSTATED = "RELEASE_PIN_UNSTATED"
        const val PRINTER_SAYS_NO_HOLD = "RELEASE_PRINTER_SAYS_NO_HOLD"
        const val WILL_HOLD = "RELEASE_WILL_HOLD"
        const val NOT_HELD = "RELEASE_NOT_HELD"
    }

    /**
     * 51.87: the hold, as one state with a cause instead of two booleans that could disagree.
     *
     * The defect the row names: `waitsForRelease` and `secureRefused` were two answers to one question,
     * so a refused hold could be read as a waiting one by any caller that checked only the first. There
     * is one field now, [Outcome.hold], and it is null when the job is not a held job at all.
     */
    enum class HoldState {
        /** The printer will hold this job until it is released. */
        WAITING,

        /** Something is still missing before the job can be held: [Outcome.missing] names what. */
        NEEDS_DECISION,

        /** The hold cannot happen and the job must not be sent as a secure job: [Outcome.message] says why. */
        REFUSED;

        /** The word the bridge carries. Lower camel so it reads as a state, not as a Kotlin name. */
        val wire: String
            get() = when (this) {
                WAITING -> "waiting"
                NEEDS_DECISION -> "needsDecision"
                REFUSED -> "refused"
            }
    }

    data class Outcome(
        /**
         * 51.87: the one hold field. Null means this is not a held job - it prints once the send is
         * accepted - and that is an absence, not a fourth state.
         */
        val hold: HoldState?,
        val missing: List<Field>,
        /**
         * One of [Reason]. A key, never a sentence: the screen words it.
         *
         * It is called `message` because the bridge has carried that field name since 43.4 and the field is
         * unchanged on the wire - only what it holds changed, from English prose to a key.
         */
        val message: String,
        /** What to send as job-hold-until: "indefinite" only when the printer listed it, else "". */
        val holdUntil: String = "",
        /** What the printer said about holding and PINs, echoed so a list screen can gate on it. */
        val printerDeclaresRelease: Boolean = false,
        /**
         * The printer said it takes a job password, which is what makes a PIN field honest. A boolean because the
         * Flutter bridge carries one: "never said" is narrowed to false here, and the line a person reads says
         * which of the two it was ([message]).
         */
        val printerSupportsPassword: Boolean = false
    )

    fun describe(
        holdForRelease: Boolean,
        printerDeclaresRelease: Boolean,
        printerDeclaresAccounting: Boolean,
        accountingRequired: Boolean,
        hasPin: Boolean,
        hasAccountId: Boolean,
        hasAccountingUserId: Boolean,
        /**
         * 43.2: the holding keywords the printer announced. "indefinite" is sent only when it is in
         * here, so the job that leaves the app is one the printer will really hold. Defaulting to
         * empty keeps a caller that has not asked the printer on the safe side: no hold claimed.
         */
        holdValues: List<String> = emptyList(),
        /**
         * 51.72: what the printer said about taking a job password - true, false, or null when it never said.
         * A printer that never said is not a printer that refused. The job is not claimed as held either way, but
         * the sentence the person reads must not tell them the printer said no.
         */
        passwordSupported: Boolean? = null
    ): Outcome {
        if (holdForRelease && !printerDeclaresRelease) {
            return Outcome(
                hold = HoldState.REFUSED,
                missing = emptyList(),
                message = Reason.NO_HELD_RELEASE_SUPPORT,
                printerDeclaresRelease = false,
                printerSupportsPassword = passwordSupported == true
            )
        }
        // The one keyword that means "wait until released". Any other holding keyword (night,
        // weekend, ...) prints on a timer, which is not what the screen promises.
        val holdUntil = if ("indefinite" in holdValues) "indefinite" else ""
        val missing = buildList {
            if (holdForRelease && !hasPin) add(Field.PIN)
            if (accountingRequired && printerDeclaresAccounting) {
                if (!hasAccountId) add(Field.ACCOUNT_ID)
                if (!hasAccountingUserId) add(Field.ACCOUNTING_USER_ID)
            }
        }
        val holdsSomehow = holdUntil.isNotEmpty() || passwordSupported == true
        val msg = when {
            missing.isNotEmpty() -> Reason.NEEDS_FIELDS
            // 51.72: the third answer gets its own sentence. Saying "this printer does not hold a job until you
            // release it" about a printer that never answered would put a refusal in its mouth.
            holdForRelease && !holdsSomehow && passwordSupported == null -> Reason.PIN_UNSTATED
            holdForRelease && !holdsSomehow -> Reason.PRINTER_SAYS_NO_HOLD
            holdForRelease -> Reason.WILL_HOLD
            // Not a held job. The line used to read "Will print now.", which the screen showed before the
            // send was even attempted - and in gate run 48218091749 the send was then refused, so the card
            // had said a print was happening when it was not. A person judges the app by whether it tells
            // him the truth about state, so this says only what the model knows: the job is not held, and
            // it prints once the send is accepted. What became of the send is the verdict area's job.
            else -> Reason.NOT_HELD
        }
        // 51.87: one state, decided once, from the same facts that decide the key above it. The three
        // are exhaustive: a held job with everything it needs waits, one missing something needs a
        // decision, and one that cannot be held at all is refused with the key as its cause.
        val hold = when {
            holdForRelease && !printerDeclaresRelease -> HoldState.REFUSED
            missing.isNotEmpty() -> HoldState.NEEDS_DECISION
            holdForRelease && !holdsSomehow -> HoldState.REFUSED
            holdForRelease -> HoldState.WAITING
            else -> null
        }
        return Outcome(
            hold = hold,
            missing = missing,
            message = msg,
            holdUntil = holdUntil,
            printerDeclaresRelease = printerDeclaresRelease,
            printerSupportsPassword = passwordSupported == true
        )
    }
}
