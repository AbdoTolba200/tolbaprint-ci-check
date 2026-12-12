package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge

/**
 * 50.13: what a cancel path sets, and what a send watches. An interface so the wiring can be witnessed on the
 * JVM - a test registers its own signal and asserts that an accepted cancel reaches it - while production's
 * implementation is the Rust flag below.
 */
interface CancelSignal {
    fun cancel()
}

/**
 * 50.13: the flag a LAN send asks between socket writes, owned by whoever started the send.
 *
 * Why this lives in Rust and not in Kotlin: the write loop is Rust's, and a Kotlin AtomicBoolean is not a
 * `&AtomicBool`. Handing the loop a callback instead would be a JNI upcall per socket write - thousands of
 * transitions for one job, cost on the hot path to make cancellation observable.
 *
 * Ownership is deliberately boring: the caller that starts the send creates the flag, registers it under the
 * job's trace id so the cancel path can set it, and closes it in a `finally` when the send returns. One owner,
 * one lifetime, no reference counting. If the process dies mid-send the pointer goes with it, which is the one
 * case where nothing can be leaked.
 */
class SendCancelFlag private constructor(
    /**
     * The address the Rust loop reads, held apart from the [pointer] accessor on purpose: a property and its own
     * getter cannot share a name - `val pointer get() = pointer` resolves to itself, which Kotlin rejects as an
     * ambiguous overload and which would recurse forever if it compiled.
     */
    private var address: Long
) : java.io.Closeable, CancelSignal {

    /** The address the Rust loop reads. 0 once closed. */
    val pointer: Long get() = address

    /** Accept the cancel. Idempotent, and a no-op after [close] rather than a write through a dead pointer. */
    override fun cancel() {
        val p = address
        if (p != 0L) RustNetBridge.nativeCancelFlagSet(p)
    }

    override fun close() {
        val p = address
        address = 0L
        if (p != 0L) RustNetBridge.nativeCancelFlagFree(p)
    }

    companion object {
        /**
         * Null when the Rust runtime is not loaded: a build without the native core has no write loop to stop,
         * and inventing a Kotlin-only flag would report a cancel that nothing consults.
         */
        fun create(): SendCancelFlag? {
            if (!RustNetBridge.isRuntimeLoaded()) return null
            return runCatching {
                val p = RustNetBridge.nativeCancelFlagNew()
                if (p == 0L) null else SendCancelFlag(p)
            }.getOrNull()
        }
    }
}
