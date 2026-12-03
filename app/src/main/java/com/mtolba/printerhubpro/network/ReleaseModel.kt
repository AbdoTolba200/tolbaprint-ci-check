package com.mtolba.printerhubpro.network

/**
 * Spec 43.4: tell the user whether a job prints now or waits for release, and which fields are still required.
 * Pure. Inputs are what the user chose and what the printer declared; a capability the printer did not declare is
 * never assumed.
 */
object ReleaseModel {
    enum class Field { PIN, ACCOUNT_ID, ACCOUNTING_USER_ID }

    data class Outcome(val waitsForRelease: Boolean, val missing: List<Field>, val message: String)

    fun describe(
        holdForRelease: Boolean,
        printerDeclaresRelease: Boolean,
        printerDeclaresAccounting: Boolean,
        accountingRequired: Boolean,
        hasPin: Boolean,
        hasAccountId: Boolean,
        hasAccountingUserId: Boolean
    ): Outcome {
        if (holdForRelease && !printerDeclaresRelease) {
            return Outcome(false, emptyList(), "This printer does not say it supports held release. The job was not held and would print now, so it is not sent as a secure job.")
        }
        val missing = buildList {
            if (holdForRelease && !hasPin) add(Field.PIN)
            if (accountingRequired && printerDeclaresAccounting) {
                if (!hasAccountId) add(Field.ACCOUNT_ID)
                if (!hasAccountingUserId) add(Field.ACCOUNTING_USER_ID)
            }
        }
        val msg = when {
            missing.isNotEmpty() -> "Needs: " + missing.joinToString(", ") { it.name }
            holdForRelease -> "Will wait at the printer until released with the PIN."
            else -> "Will print now."
        }
        return Outcome(holdForRelease && missing.isEmpty(), missing, msg)
    }
}
