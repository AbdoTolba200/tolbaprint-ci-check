package com.mtolba.printerhubpro.core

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
