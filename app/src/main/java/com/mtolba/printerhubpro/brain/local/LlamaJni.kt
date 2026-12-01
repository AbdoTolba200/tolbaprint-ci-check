package com.mtolba.printerhubpro.brain.local

/**
 * JNI surface of libtolba_llm.so. Public on purpose: the native symbol names are fixed
 * (Java_com_mtolba_printerhubpro_brain_local_LlamaJni_*). Strings cross as UTF-8 bytes.
 * Do not call directly; use [LlamaEngine].
 */
class LlamaJni {
    /** metrics[0] = load ms. Returns a native handle, 0 on failure (see [nativeLastError]). */
    external fun nativeLoad(path: ByteArray, backendDir: ByteArray, nCtx: Int, nThreads: Int, metrics: LongArray): Long

    /** metrics: promptTokens, newTokens, prefillMs, decodeMs, stopCode. Null text on error. */
    external fun nativeGenerate(
        handle: Long,
        prompt: ByteArray,
        grammar: ByteArray,
        maxNew: Int,
        budgetMs: Long,
        metrics: LongArray,
    ): ByteArray?

    external fun nativeCancel(handle: Long)

    external fun nativeFree(handle: Long)

    external fun nativeLastError(): String

    external fun nativeSystemInfo(): String

    companion object {
        /** False in builds without -PenableLlm, on non-arm64 ABIs, or if the library is missing. */
        val available: Boolean by lazy {
            try {
                System.loadLibrary("tolba_llm")
                true
            } catch (e: UnsatisfiedLinkError) {
                false
            }
        }
    }
}
