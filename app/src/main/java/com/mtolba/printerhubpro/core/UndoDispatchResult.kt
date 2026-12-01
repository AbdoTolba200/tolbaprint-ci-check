package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract

/**
 * 62c: what a dispatch attempt produced. The dispatch lambda classifies, because only it knows the
 * exception types; the registry carries the answer to the UI unchanged. Without this, an
 * interrupted-send exception thrown inside the hold was swallowed by the registry and the user was
 * never offered the choice dialog.
 *
 * Pure Kotlin, no Android, so the behaviour is unit-testable.
 */
data class UndoDispatchResult(val ok: Boolean, val failureCode: String = "", val failureKey: String = "") {
    companion object {
        fun success(): UndoDispatchResult = UndoDispatchResult(true)
        fun failed(code: String, key: String = ""): UndoDispatchResult = UndoDispatchResult(false, code, key)
    }
}

/** What a finished dispatch does to the hold. Pure, so the rule is tested rather than assumed. */
data class UndoFinish(val state: String, val failureCode: String, val failureKey: String)

/**
 * The state a dispatch result leaves behind: a success is DISPATCHED with no failure, a classified
 * failure is FAILED carrying its code and key, and a failure with a blank code falls back to
 * DISPATCH_FAILED rather than reaching the UI as an empty string.
 */
fun finishOf(result: UndoDispatchResult): UndoFinish =
    if (result.ok) {
        UndoFinish("DISPATCHED", "", "")
    } else {
        UndoFinish("FAILED", result.failureCode.ifBlank { FlutterUiBridgeContract.ErrorCodes.DISPATCH_FAILED }, result.failureKey)
    }

/** A lambda that threw instead of classifying still has to end honestly: failed, no key. */
fun finishForThrowable(): UndoFinish =
    UndoFinish("FAILED", FlutterUiBridgeContract.ErrorCodes.DISPATCH_FAILED, "")
