package com.mtolba.printerhubpro.scan

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16a16: the scan's cancel request, from the job that owns the scan to the chunk the copy loop is on.
 *
 * The copy loop's own stop rules are [ScanCopyTest]'s. What is asserted here is the link that was
 * missing: nothing in production ever set the flag, so `cancelled` was `{ false }` at the only call
 * site and a blocking socket read could not be stopped at all.
 *
 * What this catches: a cancel hook that never fires (the flag stays false and the copy runs to the
 * end of the page), and a flag that is only read between pages instead of between chunks (the copy
 * would stop at the page boundary, which for a 32 MB page is minutes later).
 */
class ScanCancellationTest {

    @Test
    fun `a cancelled job sets the flag the copy loop reads`() {
        val job = Job()
        val flag = ScanCancellation.flagFor(job)
        assertFalse("a running job has not asked for a stop", flag.get())
        job.cancel()
        assertTrue("a cancelled job must reach the flag, or the read never stops", flag.get())
    }

    @Test
    fun `a flag set while the page arrives stops the copy at the next chunk`() {
        val job = Job()
        val flag = ScanCancellation.flagFor(job)
        var reads = 0
        val input = object : InputStream() {
            override fun read(): Int = throw AssertionError("the copy reads in chunks, not byte by byte")

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads++
                // The stop arrives while the page is arriving, from the job's own cancellation.
                if (reads == 2) job.cancel()
                if (reads > 4) return -1
                b.fill(0x11.toByte(), off, off + len)
                return len
            }
        }

        val result = ScanCopy.copyCapped(
            input = input,
            output = ByteArrayOutputStream(),
            jobBytesBefore = 0L,
            cancelled = { flag.get() },
            deadlineAtMs = null,
            nowMs = { 0L }
        )

        assertEquals(
            "the copy must report a cancel, not a complete page",
            ScanCopy.Stop.CANCELLED,
            result.stop
        )
        assertEquals(
            "and stop at the chunk after the flag was set, not at the end of the page",
            2L * ScanCopy.CHUNK_BYTES,
            result.bytes
        )
    }
}
