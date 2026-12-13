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
 * Lifetime: one owner, but two threads. The send holds the flag's address for the whole native call while the
 * cancel path may write through the same address from the UI thread, and either may finish first. So the address
 * is never read without a use: [cancel] and [withAddress] take one, [close] frees only when the last use is given
 * back, and no address ever leaves this class. Without that, a cancel that reads the address just before [close]
 * frees it writes through dead memory, and a send can hand the engine an address whose allocation is already gone.
 */
class SendCancelFlag private constructor(
    private val native: Native
) : java.io.Closeable, CancelSignal {

    /**
     * The native calls, behind an interface so the lifetime rules can be witnessed on the JVM. Production's
     * implementation is [RustNative] over the same flag functions the engine uses.
     */
    internal interface Native {
        fun newPointer(): Long
        fun set(pointer: Long)
        fun free(pointer: Long)
    }

    private val lock = Any()

    /** The address the Rust loop reads. 0 once freed. Guarded by [lock]; never handed outside. */
    private var address: Long = native.newPointer()

    /** How many threads are inside the engine with the address right now. Guarded by [lock]. */
    private var uses: Int = 0

    /** Set by the first [close] and never cleared: a closed flag refuses both a cancel and a send. */
    private var closing: Boolean = false

    init {
        require(address != 0L) { "the engine did not hand out a cancel flag" }
    }

    /** True once [close] has been called. A closed flag refuses both a send and a cancel. */
    val isClosed: Boolean get() = synchronized(lock) { closing }

    /**
     * Accept the cancel. Idempotent, and a no-op after [close] rather than a write through a dead pointer.
     *
     * A cancel that arrives while the send is inside the engine is the normal case, not the exception: it takes a
     * use, so the free waits for the write to return.
     */
    override fun cancel() {
        val p = beginUse() ?: return
        try {
            native.set(p)
        } finally {
            endUse()
        }
    }

    /**
     * Run [block] with the address while holding a use, so the allocation cannot be freed under it. The address
     * is a parameter of the block, not a field anyone can keep: nothing outside this class stores it.
     *
     * Throws when the flag is already closed. A send handed a closed flag must fail here rather than run without
     * a stop - sending uncancellable is the failure this class exists to prevent, and it would be silent.
     */
    internal fun <T> withAddress(block: (Long) -> T): T {
        val p = beginUse() ?: throw IllegalStateException(
            "the cancel flag was closed before the send started; sending now would be uncancellable"
        )
        try {
            return block(p)
        } finally {
            endUse()
        }
    }

    /** Free the flag, or arrange for the last in-flight use to free it. Idempotent: a second close frees nothing. */
    override fun close() {
        val toFree = synchronized(lock) {
            if (closing) return
            closing = true
            takeIfUnused()
        }
        if (toFree != 0L) native.free(toFree)
    }

    /** The address for one use, or null when the flag is closed. Paired with [endUse] in a finally. */
    private fun beginUse(): Long? = synchronized(lock) {
        if (closing || address == 0L) return null
        uses += 1
        address
    }

    private fun endUse() {
        val toFree = synchronized(lock) {
            uses -= 1
            takeIfUnused()
        }
        if (toFree != 0L) native.free(toFree)
    }

    /** The address to free now, or 0. Called under [lock]; clears it so it can only be freed once. */
    private fun takeIfUnused(): Long {
        if (!closing || uses > 0 || address == 0L) return 0L
        val p = address
        address = 0L
        return p
    }

    private object RustNative : Native {
        override fun newPointer(): Long = RustNetBridge.nativeCancelFlagNew()
        override fun set(pointer: Long) = RustNetBridge.nativeCancelFlagSet(pointer)
        override fun free(pointer: Long) = RustNetBridge.nativeCancelFlagFree(pointer)
    }

    companion object {
        /**
         * Null when the Rust runtime is not loaded: a build without the native core has no write loop to stop,
         * and inventing a Kotlin-only flag would report a cancel that nothing consults.
         */
        fun create(): SendCancelFlag? {
            if (!RustNetBridge.isRuntimeLoaded()) return null
            return createWith(RustNative)
        }

        /** The same construction over any [Native], so the lifetime rules can be witnessed without the engine. */
        internal fun createWith(native: Native): SendCancelFlag? = runCatching {
            SendCancelFlag(native)
        }.getOrNull()
    }
}
