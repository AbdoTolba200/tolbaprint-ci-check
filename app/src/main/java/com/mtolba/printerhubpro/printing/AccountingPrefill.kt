package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge

/**
 * Row 43.6: the account fields a job really carries.
 *
 * A person sets a printer's accounting defaults on its settings screen, sees them saved, and expects the
 * next job to be accounted. The store held them and nothing on the print path read them, so the saved
 * value looked right and had no effect. This is the one decision that joins the two: what this job
 * named, then the printer's saved defaults, then nothing.
 *
 * Field by field on purpose. A job that names only the accounting user keeps it and takes the account id
 * from the defaults, and a job that names both is never overridden by a saved value. Nothing is invented:
 * no defaults and no job value is an empty pair, which the wire omits entirely.
 */
object AccountingPrefill {

    data class Effective(val accountId: String, val accountingUserId: String) {
        val isEmpty: Boolean get() = accountId.isEmpty() && accountingUserId.isEmpty()
    }

    /** What the job carries, given what it named and what the printer has saved. */
    fun resolve(
        jobAccountId: String,
        jobAccountingUserId: String,
        saved: PrinterAccountingDefaultsCore.Defaults?
    ): Effective = Effective(
        accountId = jobAccountId.trim().ifEmpty { saved?.accountId.orEmpty() },
        accountingUserId = jobAccountingUserId.trim().ifEmpty { saved?.accountingUserId.orEmpty() }
    )

    /**
     * The job options the print path sends, with the printer's saved defaults filling the fields this
     * job left empty. The caller passes the options it already built, so every other field is untouched.
     */
    fun apply(
        options: RustNetBridge.IppJobOptions,
        saved: PrinterAccountingDefaultsCore.Defaults?
    ): RustNetBridge.IppJobOptions {
        val effective = resolve(options.jobAccountId, options.jobAccountingUserId, saved)
        if (effective.accountId == options.jobAccountId &&
            effective.accountingUserId == options.jobAccountingUserId
        ) {
            return options
        }
        return options.copy(
            jobAccountId = effective.accountId,
            jobAccountingUserId = effective.accountingUserId
        )
    }
}
