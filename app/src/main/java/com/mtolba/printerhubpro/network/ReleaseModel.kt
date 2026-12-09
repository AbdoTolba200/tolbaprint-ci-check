package com.mtolba.printerhubpro.network

/**
 * Spec 43.4: tell the user whether a job prints now or waits for release, and which fields are still required.
 * Pure. Inputs are what the user chose and what the printer declared; a capability the printer did not declare is
 * never assumed.
 */
object ReleaseModel {
    enum class Field { PIN, ACCOUNT_ID, ACCOUNTING_USER_ID }

    data class Outcome(
        val waitsForRelease: Boolean,
        val missing: List<Field>,
        val message: String,
        /** What to send as job-hold-until: "indefinite" only when the printer listed it, else "". */
        val holdUntil: String = "",
        /** True when a secure job was asked for and this printer cannot hold one: it must not be sent. */
        val secureRefused: Boolean = false,
        /** What the printer said about holding and PINs, echoed so a list screen can gate on it. */
        val printerDeclaresRelease: Boolean = false,
        /** The printer said it takes a job password, which is what makes a PIN field honest. */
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
        /** The printer said it takes a job password. A PIN-only job is a real hold on such a printer. */
        passwordSupported: Boolean = false
    ): Outcome {
        if (holdForRelease && !printerDeclaresRelease) {
            return Outcome(
                false,
                emptyList(),
                "This printer does not say it supports held release. The job was not held and would print now, so it is not sent as a secure job.",
                secureRefused = true,
                printerDeclaresRelease = false,
                printerSupportsPassword = passwordSupported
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
        val holdsSomehow = holdUntil.isNotEmpty() || passwordSupported
        val msg = when {
            missing.isNotEmpty() -> "Needs: " + missing.joinToString(", ") { it.name }
            holdForRelease && !holdsSomehow ->
                "This printer does not hold a job until you release it, so the job would not wait for the PIN. You can still print it without a PIN. Nothing was sent as a secure job."
            holdForRelease -> "Will wait at the printer until released with the PIN."
            // Not a held job. The line used to read "Will print now.", which the screen showed before the
            // send was even attempted - and in gate run 48218091749 the send was then refused, so the card
            // had said a print was happening when it was not. A person judges the app by whether it tells
            // him the truth about state, so this says only what the model knows: the job is not held, and
            // it prints once the send is accepted. What became of the send is the verdict area's job.
            else -> "Not held at the printer: it prints when the send is accepted."
        }
        return Outcome(
            waitsForRelease = holdForRelease && missing.isEmpty() && holdsSomehow,
            missing = missing,
            message = msg,
            holdUntil = holdUntil,
            secureRefused = holdForRelease && missing.isEmpty() && !holdsSomehow,
            printerDeclaresRelease = printerDeclaresRelease,
            printerSupportsPassword = passwordSupported
        )
    }
}
