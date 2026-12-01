package com.mtolba.printerhubpro.core

/**
 * 62c: the map `getUndoHoldState` returns, built without Android so it can be tested on the JVM.
 *
 * A failed hold carries `failureCode` and, when the failure was an interrupted send, `failureKey`:
 * that is the key `resolveInterruptedSend` needs, so the UI can offer the same choice it gets on the
 * immediate path instead of a bare "dispatch failed".
 */
object UndoHoldStateView {
    fun of(
        state: String,
        failureCode: String,
        failureKey: String,
        remainingMs: Long?,
        label: String,
        printerName: String
    ): Map<String, Any?> = mapOf(
        "state" to state,
        "remainingMs" to remainingMs,
        // Blank means there is no such hold (UNKNOWN_HOLD), so the UI gets null rather than an empty
        // string it could mistake for a real one.
        "label" to label.ifEmpty { null },
        "printerName" to printerName.ifEmpty { null },
        "failureCode" to failureCode.ifEmpty { null },
        "failureKey" to failureKey.ifEmpty { null },
        // true only while undo can still work
        "undoPossible" to (state == "HELD" && (remainingMs ?: 0L) > 0L)
    )
}
