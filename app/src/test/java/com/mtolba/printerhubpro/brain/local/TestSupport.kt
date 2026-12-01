package com.mtolba.printerhubpro.brain.local

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

internal fun sha256(b: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { String.format("%02x", it) }

internal class MemoryLocation(
    var bytes: ByteArray,
    var descriptorOverride: ModelDescriptor? = null,
    var packaged: Boolean = true,
) : ModelLocation {
    val opens = AtomicInteger()
    override fun descriptor(): ModelDescriptor? =
        if (!packaged) null else descriptorOverride ?: ModelDescriptor("m", "m.gguf", bytes.size.toLong(), sha256(bytes), "Q4_K_M")

    override fun open(): InputStream {
        opens.incrementAndGet()
        return ByteArrayInputStream(bytes)
    }
}

internal class FakeEngine(
    var loadFails: Boolean = false,
    var result: () -> GenerationResult = {
        GenerationResult("{\"kind\":\"invoice\"}", 40, 6, 20, 30, StopReason.JSON_CLOSED)
    },
) : LlmEngine {
    @Volatile var cancelled = false
    @Volatile var closed = false
    val started = CountDownLatch(1)
    val calls = AtomicInteger()
    @Volatile var block: CountDownLatch? = null

    override fun load(modelPath: String, contextSize: Int, threads: Int): Long {
        if (loadFails) throw LlmException("boom")
        check(File(modelPath).isFile)
        check(contextSize <= 4096)
        return 123
    }

    override fun generate(request: GenerationRequest): GenerationResult {
        calls.incrementAndGet()
        started.countDown()
        block?.let { b ->
            // Simulates a native loop that returns once cancel() is called.
            while (!cancelled && b.count > 0) Thread.sleep(5)
            if (cancelled) return GenerationResult("", 10, 0, 5, 0, StopReason.CANCELLED)
        }
        return result()
    }

    override fun cancel() { cancelled = true }
    override fun close() { closed = true }
}
