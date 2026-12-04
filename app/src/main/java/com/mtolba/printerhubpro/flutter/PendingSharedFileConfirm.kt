package com.mtolba.printerhubpro.flutter

/**
 * confirmSharedFile's ordering rule: the waiting files are cleared only AFTER preparation succeeds, so a
 * failed confirm leaves the file waiting for a retry or dismissSharedFile. Only the files that were
 * waiting when the confirm started are cleared; one that arrives meanwhile stays. Pure and testable.
 * Written, not compiled, not run.
 */
object PendingSharedFileConfirm {
    suspend fun <T, R> confirm(
        waiting: () -> List<T>,
        clear: (List<T>) -> Unit,
        prepare: suspend (T) -> R
    ): R {
        val snapshot = waiting()
        val first = snapshot.firstOrNull() ?: error("No shared file is waiting")
        val result = prepare(first)
        clear(snapshot)
        return result
    }
}
