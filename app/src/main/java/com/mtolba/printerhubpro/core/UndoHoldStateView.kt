package com.mtolba.printerhubpro.core

/**
 * 62c: the map `getUndoHoldState` returns, built without Android so it can be tested on the JVM.
 *
 * A failed hold carries `failureCode` and, when the failure was an interrupted send, `failureKey`:
 * that is the key `resolveInterruptedSend` needs, so the UI can offer the same choice it gets on the
 * immediate path instead of a bare "dispatch failed".
 *
 * 38.21: `failureMessage` is the sentence a person reads. It is a separate field because `failureKey`
 * is an opaque key: a refusal sentence put there could never be shown, and would look like a key that
 * does not resolve.
 */
object UndoHoldStateView {
    fun of(
        state: String,
        failureCode: String,
        failureKey: String,
        remainingMs: Long?,
        label: String,
        printerName: String,
        /** 38.21: the sentence to show beside the code. Empty when the failure carries none. */
        failureMessage: String = "",
        /** 51.71: the same sentence in English when the host has one; empty when it has none. */
        failureMessageEn: String = ""
    ): Map<String, Any?> = mapOf(
        "state" to state,
        "remainingMs" to remainingMs,
        // Blank means there is no such hold (UNKNOWN_HOLD), so the UI gets null rather than an empty
        // string it could mistake for a real one.
        "label" to label.ifEmpty { null },
        "printerName" to printerName.ifEmpty { null },
        "failureCode" to failureCode.ifEmpty { null },
        "failureKey" to failureKey.ifEmpty { null },
        "failureMessage" to failureMessage.ifEmpty { null },
        // 51.71: the English rendering of the same reasons, so an English screen names the tray that
        // changed instead of the app's generic sentence for the code.
        "failureMessageEn" to failureMessageEn.ifEmpty { null },
        // true only while undo can still work
        "undoPossible" to (state == "HELD" && (remainingMs ?: 0L) > 0L)
    )
}
