package com.mtolba.printerhubpro.printing

/**
 * 43.2/43.5: the job-account-id and job-accounting-user-id of one submission, by request trace id. Memory only, like
 * the secure-print PIN. An entry exists only for a value that passed [validate]; the values are never logged.
 * Written, not compiled, not run.
 */
class JobAccountingStore(private val maxEntries: Int = 50) {
    data class Entry(val accountId: String, val accountingUserId: String)

    private val map = LinkedHashMap<String, Entry>()

    /** Null when both values are usable. Otherwise the code: ACCOUNT_ID_INVALID or ACCOUNTING_USER_ID_INVALID. */
    fun validate(accountId: String, accountingUserId: String): String? = when {
        !usable(accountId) -> "ACCOUNT_ID_INVALID"
        !usable(accountingUserId) -> "ACCOUNTING_USER_ID_INVALID"
        else -> null
    }

    private fun usable(v: String) = v.isNotBlank() && v.length <= 255 && v.none { it.isISOControl() }

    @Synchronized fun put(traceId: String, accountId: String, accountingUserId: String): Boolean {
        if (traceId.isBlank() || validate(accountId, accountingUserId) != null) return false
        map.remove(traceId)
        map[traceId] = Entry(accountId.trim(), accountingUserId.trim())
        while (map.size > maxEntries) map.remove(map.keys.first())
        return true
    }

    @Synchronized fun peek(traceId: String): Entry? = map[traceId]

    @Synchronized fun clear(traceId: String) { map.remove(traceId) }

    companion object {
        /** The sentence added to a result when the printer accepted the job but ignored the account fields. */
        const val IGNORED_NOTICE = "The printer accepted the job but ignored the account fields, so the job is not accounted."
    }
}
