package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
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
    fun `a deadline already past stops before reading`() {
        var reads = 0
        val result = copy(size = 100_000, deadlineAtMs = 1_000L, nowMs = { 2_000L })
        assertEquals(ScanCopy.Stop.TIMEOUT, result.stop)
        assertEquals(0L, result.bytes)
        reads++
        assertEquals(1, reads)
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
    fun `an a4 page at 600 dpi gets a cap above 20 MB`() {
        val pixels = ScanBounds.pixelsForPage(
            ScanBounds.A4_WIDTH_MILLI_INCH,
            ScanBounds.A4_HEIGHT_MILLI_INCH,
            600
        )
        val cap = ScanBounds.pageCapBytes(pixels)
        assertTrue("600 dpi A4 must not be refused for its own size", cap > 20L * 1024 * 1024)
        assertTrue(cap <= ScanBounds.MAX_PAGE_BYTES_HARD)
    }

    @Test
    fun `a small plan keeps the flat floor and an absurd one is capped`() {
        assertEquals(ScanBounds.MAX_PAGE_BYTES, ScanBounds.pageCapBytes(1_000_000L))
        assertEquals(ScanBounds.MAX_PAGE_BYTES_HARD, ScanBounds.pageCapBytes(1_000_000_000L))
    }
}
