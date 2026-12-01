package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * 16a10: the page copy loop. These are the rules a device would otherwise have to prove: the caps
 * hold, a trickle cannot outlive the deadline, and a cancel is felt within one chunk.
 */
class ScanCopyTest {

    private fun copy(
        size: Int,
        cancelled: () -> Boolean = { false },
        deadlineAtMs: Long? = null,
        nowMs: () -> Long = { 0L },
        jobBytesBefore: Long = 0L,
        pageCapBytes: Long = ScanBounds.MAX_PAGE_BYTES,
        jobCapBytes: Long = ScanBounds.MAX_JOB_BYTES
    ): ScanCopy.Result {
        val input = ByteArrayInputStream(ByteArray(size) { 7 })
        val output = ByteArrayOutputStream()
        val result = ScanCopy.copyCapped(
            input = input,
            output = output,
            jobBytesBefore = jobBytesBefore,
            cancelled = cancelled,
            deadlineAtMs = deadlineAtMs,
            nowMs = nowMs,
            pageCapBytes = pageCapBytes,
            jobCapBytes = jobCapBytes
        )
        assertEquals("what it says it wrote is what it wrote", result.bytes, output.size().toLong())
        return result
    }

    @Test
    fun `a complete stream is copied to the end`() {
        val result = copy(size = 40_000)
        assertEquals(ScanCopy.Stop.DONE, result.stop)
        assertEquals(40_000L, result.bytes)
        assertTrue(result.complete)
    }

    @Test
    fun `an oversize page stops at the cap`() {
        val cap = 32_768L
        val result = copy(size = 100_000, pageCapBytes = cap)
        assertEquals(ScanCopy.Stop.TOO_LARGE, result.stop)
        assertTrue(result.bytes <= cap)
    }

    @Test
    fun `an oversize job stops even when the page is small`() {
        val result = copy(size = 40_000, jobBytesBefore = ScanBounds.MAX_JOB_BYTES - 1_000)
        assertEquals(ScanCopy.Stop.TOO_LARGE, result.stop)
        assertTrue(result.bytes <= 1_000)
    }

    @Test
    fun `a cancel is felt after the first chunk`() {
        var chunks = 0
        val result = copy(size = 100_000, cancelled = { chunks++ > 0 })
        assertEquals(ScanCopy.Stop.CANCELLED, result.stop)
        assertEquals(ScanCopy.CHUNK_BYTES.toLong(), result.bytes)
    }

    @Test
    fun `a deadline already past never touches the stream`() {
        // A stream that throws if it is read at all: "stopped before reading" is a claim the stream can
        // prove, unlike a byte count that a zero-length read would also produce.
        val input = object : java.io.InputStream() {
            override fun read(): Int = throw AssertionError("the stream must not be read")
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                throw AssertionError("the stream must not be read")
        }
        val output = ByteArrayOutputStream()
        val result = ScanCopy.copyCapped(
            input = input,
            output = output,
            jobBytesBefore = 0L,
            cancelled = { false },
            deadlineAtMs = 1_000L,
            nowMs = { 2_000L }
        )
        assertEquals(ScanCopy.Stop.TIMEOUT, result.stop)
        assertEquals(0, output.size())
    }

    @Test
    fun `a trickle hits the deadline instead of running forever`() {
        var now = 0L
        // Every read advances the clock by 400 ms, so a 1 s deadline stops it within a few chunks.
        val result = copy(
            size = 1_000_000,
            deadlineAtMs = 1_000L,
            nowMs = { now.also { now += 400L } }
        )
        assertEquals(ScanCopy.Stop.TIMEOUT, result.stop)
        assertTrue(result.bytes < 100_000L)
    }

    @Test
    fun `an a4 page at 600 dpi gets a cap above the 32 MB floor`() {
        val pixels = ScanBounds.pixelsForPage(
            ScanBounds.A4_WIDTH_MILLI_INCH,
            ScanBounds.A4_HEIGHT_MILLI_INCH,
            600
        )
        val cap = ScanBounds.pageCapBytes(pixels)
        assertTrue("600 dpi A4 must move the cap, not sit under the floor", cap > ScanBounds.MAX_PAGE_BYTES)
        assertTrue(cap <= ScanBounds.MAX_PAGE_BYTES_HARD)
    }

    @Test
    fun `an a4 plan at 300 dpi is exactly the floor`() {
        val pixels = ScanBounds.pixelsForPage(
            ScanBounds.A4_WIDTH_MILLI_INCH,
            ScanBounds.A4_HEIGHT_MILLI_INCH,
            300
        )
        assertEquals(ScanBounds.MAX_PAGE_BYTES, ScanBounds.pageCapBytes(pixels))
    }

    @Test
    fun `an absurd plan is held at the hard ceiling`() {
        assertEquals(ScanBounds.MAX_PAGE_BYTES_HARD, ScanBounds.pageCapBytes(1_000_000_000L))
    }

    @Test
    fun `a page that stops early leaves no file behind`() {
        val dir = java.nio.file.Files.createTempDirectory("scancopy").toFile()
        try {
            val cases = listOf<Pair<String, (java.io.File, ByteArrayInputStream) -> ScanCopy.Result>>(
                "too large" to { file, input ->
                    ScanCopy.copyToFile(input, file, 0L, { false }, null, { 0L }, pageCapBytes = 1_024L)
                },
                "timeout" to { file, input ->
                    ScanCopy.copyToFile(input, file, 0L, { false }, 1_000L, { 2_000L })
                },
                "cancelled" to { file, input ->
                    ScanCopy.copyToFile(input, file, 0L, { true }, null, { 0L })
                }
            )
            cases.forEach { (name, run) ->
                val file = java.io.File(dir, "page-$name.jpg")
                val result = run(file, ByteArrayInputStream(ByteArray(64 * 1024)))
                assertTrue("$name must stop early", !result.complete)
                assertTrue("$name must leave no file", !file.exists())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a complete copy keeps its file`() {
        val dir = java.nio.file.Files.createTempDirectory("scancopy").toFile()
        try {
            val file = java.io.File(dir, "page.jpg")
            val result = ScanCopy.copyToFile(
                ByteArrayInputStream(ByteArray(40_000)), file, 0L, { false }, null, { 0L }
            )
            assertEquals(ScanCopy.Stop.DONE, result.stop)
            assertTrue(file.exists())
            assertEquals(40_000L, file.length())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a header that cannot be read is a pdf failure and an oversize one is too large`() {
        assertEquals("PDF_ASSEMBLY_FAILED", ScanBounds.decodeVerdict(0, 100))
        assertEquals("PDF_ASSEMBLY_FAILED", ScanBounds.decodeVerdict(100, -1))
        assertEquals("SCAN_TOO_LARGE", ScanBounds.decodeVerdict(20_000, 20_000))
        assertEquals(null, ScanBounds.decodeVerdict(2_000, 3_000))
    }

    /**
     * 16a12: a stream that breaks halfway. The partial page must not survive, because a short file that
     * looks like a page is exactly what a half-received scan would otherwise hand to the PDF builder.
     */
    @Test
    fun anIoErrorHalfwayLeavesNoFile() {
        val file = java.nio.file.Files.createTempFile("scanpage", ".jpg").toFile()
        file.writeBytes(ByteArray(16))
        val input = object : java.io.InputStream() {
            private var sent = 0
            override fun read(): Int = throw java.io.IOException("boom")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (sent == 0) {
                    sent = 8
                    for (i in off until off + 8) b[i] = 1
                    return 8
                }
                throw java.io.IOException("boom")
            }
        }
        var thrown: Throwable? = null
        try {
            ScanCopy.copyToFile(input, file, jobBytesBefore = 0L, cancelled = { false }, deadlineAtMs = null, nowMs = { 0L })
        } catch (t: Throwable) {
            thrown = t
        }
        assertTrue("the IO error still reaches the caller", thrown is java.io.IOException)
        assertFalse("a partial page is not a page", file.exists())
    }
}
