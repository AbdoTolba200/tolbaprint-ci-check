package com.mtolba.printerhubpro.brain.local

/** [LlmEngine] backed by llama.cpp through [LlamaJni]. */
class LlamaEngine(private val nativeLibraryDir: String) : LlmEngine {
    private val jni = LlamaJni()

    @Volatile
    private var handle: Long = 0L

    override fun load(modelPath: String, contextSize: Int, threads: Int): Long {
        if (!LlamaJni.available) throw UnsatisfiedLinkError("libtolba_llm.so not available")
        val metrics = LongArray(1)
        val h = jni.nativeLoad(
            modelPath.toByteArray(Charsets.UTF_8),
            nativeLibraryDir.toByteArray(Charsets.UTF_8),
            contextSize,
            threads,
            metrics,
        )
        if (h == 0L) throw LlmException("load failed: " + jni.nativeLastError())
        handle = h
        return metrics[0]
    }

    override fun generate(request: GenerationRequest): GenerationResult {
        val h = handle
        if (h == 0L) throw LlmException("not loaded")
        val m = LongArray(5)
        val out = jni.nativeGenerate(
            h,
            request.prompt.toByteArray(Charsets.UTF_8),
            request.grammar.toByteArray(Charsets.UTF_8),
            request.maxNewTokens,
            request.budgetMs,
            m,
        )
        val stop = StopReason.fromCode(m[4])
        if (out == null || stop == StopReason.ERROR || stop == StopReason.CONTEXT_FULL) {
            throw LlmException(if (stop == StopReason.CONTEXT_FULL) "context full" else "generate failed")
        }
        return GenerationResult(
            text = String(out, Charsets.UTF_8),
            promptTokens = m[0].toInt(),
            newTokens = m[1].toInt(),
            prefillMs = m[2],
            decodeMs = m[3],
            stop = stop,
        )
    }

    override fun cancel() {
        val h = handle
        if (h != 0L) jni.nativeCancel(h)
    }

    @Synchronized
    override fun close() {
        val h = handle
        handle = 0L
        if (h != 0L) jni.nativeFree(h)
    }
}
