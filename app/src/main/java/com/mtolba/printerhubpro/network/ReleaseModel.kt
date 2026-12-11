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

    data class Outcome(
        val waitsForRelease: Boolean,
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
        /** True when a secure job was asked for and this printer cannot hold one: it must not be sent. */
        val secureRefused: Boolean = false,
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
                false,
                emptyList(),
                Reason.NO_HELD_RELEASE_SUPPORT,
                secureRefused = true,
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
        return Outcome(
            waitsForRelease = holdForRelease && missing.isEmpty() && holdsSomehow,
            missing = missing,
            message = msg,
            holdUntil = holdUntil,
            secureRefused = holdForRelease && missing.isEmpty() && !holdsSomehow,
            printerDeclaresRelease = printerDeclaresRelease,
            printerSupportsPassword = passwordSupported == true
        )
    }
}
