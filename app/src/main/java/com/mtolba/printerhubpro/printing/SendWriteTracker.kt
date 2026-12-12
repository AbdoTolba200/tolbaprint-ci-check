package com.mtolba.printerhubpro.printing

/**
 * 34.24: tells a send that failed before anything left the app from one that failed after part of it did.
 *
 * One tracker lives for a whole send call, across every copy, because the rule is about the job: once any byte
 * has gone out (including all of copy 1), a later failure, even at byte 0 of copy 2, is uncertain, since part of
 * the job may have printed. Only a failure before the first byte stays the plain exception the sender threw.
 * USB and Bluetooth have no outcome field from a native layer, so the call site records each successful write
 * with [wrote] and passes what it caught to [classify].
 */
class SendWriteTracker(
    /**
     * 50.13: asked before every chunk is written. The tracker is the one object that already travels from the
     * send into each write loop - the transports build it and hand it to writeChunked/writeUsbBuffer - so the
     * cancel check rides on it instead of becoming a parameter on five transport signatures, which is five
     * more places to forget. Null means no job to cancel (a probe, a preview, a test that drives the loop
     * directly), and then the loop writes as it always did.
     */
    private val cancelCheck: (() -> Unit)? = null
) {
    var wroteAnything: Boolean = false
        private set

    /** 50.13.a: how much of the job reached the transport, so a cancel can say how much it stopped after. */
    var bytesWritten: Long = 0L
        private set

    /**
     * Throws when the job this send belongs to has been cancelled. A loop calls this before each chunk, so a
     * cancel accepted between two chunks stops the payload at that boundary rather than after it.
     */
    fun checkCancel() {
        cancelCheck?.invoke()
    }

    /** Call after a write call returned successfully, with how many bytes that call took. */
    fun wrote(bytes: Int = 0) {
        wroteAnything = true
        if (bytes > 0) bytesWritten += bytes.toLong()
    }

    /** The exception to throw for [e]: [e] itself when nothing was written, or when it already says what happened. */
    fun classify(label: String, e: Exception): Exception = when {
        !wroteAnything -> e
        // 50.13.a: a cancel after bytes went out is not the clean cancel. The count is what makes the difference
        // expressible, so the caller records "cancelled after N bytes" instead of "cancelled by the user".
        e is PrintJobCanceledSignal && e !is PrintCanceledAfterDataSignal && bytesWritten > 0 ->
            PrintCanceledAfterDataSignal(
                bytesWritten,
                "$label: cancelled after $bytesWritten bytes reached the printer, so part of the job may have printed."
            )
        e is PrintOutcomeUncertainException || e is PrintJobCanceledSignal -> e
        else -> PrintOutcomeUncertainException(
            "$label: the send stopped after data reached the printer, so it may have printed. ${e.message ?: e.javaClass.simpleName}"
        )
    }
}
