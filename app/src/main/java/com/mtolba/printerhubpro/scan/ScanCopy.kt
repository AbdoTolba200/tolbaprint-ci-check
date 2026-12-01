package com.mtolba.printerhubpro.scan

import java.io.InputStream
import java.io.OutputStream

/**
 * 16a10: the page copy loop as one pure function, so its stop rules can be tested without a device.
 *
 * Every byte that arrives is counted, because `Content-Length` can be missing or wrong. The checks run
 * per chunk and not only between pages: a scanner that trickles one byte a second never trips a read
 * timeout, so the deadline and the cancel request have to be checked inside the copy.
 *
 * An IO error is not caught here. It propagates to the caller, which already has to delete the partial
 * file; swallowing it would turn a broken connection into a short page that looks complete.
 */
object ScanCopy {

    /** Why a copy stopped. Only [DONE] leaves a complete page behind. */
    enum class Stop { DONE, CANCELLED, TIMEOUT, TOO_LARGE }

    /** What was copied and why it stopped. [bytes] is what was written, never what was announced. */
    data class Result(val bytes: Long, val stop: Stop) {
        val complete: Boolean get() = stop == Stop.DONE
    }

    /** 16 KB is a page-sized buffer, small enough that a cancel is felt within a chunk. */
    const val CHUNK_BYTES = 16 * 1024

    /**
     * Copies [input] into [file] and keeps the file only when the copy ran to the end.
     *
     * 16a11: [copyCapped] RETURNS on a cap, a deadline or a cancel, so "it came back" is not "the page
     * is whole". A partial page is deleted here, before the caller can mistake it for a page, and an IO
     * error deletes it too while still propagating.
     */
    fun copyToFile(
        input: InputStream,
        file: java.io.File,
        jobBytesBefore: Long,
        cancelled: () -> Boolean,
        deadlineAtMs: Long?,
        nowMs: () -> Long,
        pageCapBytes: Long = ScanBounds.MAX_PAGE_BYTES,
        jobCapBytes: Long = ScanBounds.MAX_JOB_BYTES
    ): Result {
        var result: Result? = null
        try {
            file.outputStream().use { output ->
                result = copyCapped(
                    input = input,
                    output = output,
                    jobBytesBefore = jobBytesBefore,
                    cancelled = cancelled,
                    deadlineAtMs = deadlineAtMs,
                    nowMs = nowMs,
                    pageCapBytes = pageCapBytes,
                    jobCapBytes = jobCapBytes
                )
            }
        } finally {
            if (result?.stop != Stop.DONE) file.delete()
        }
        return result ?: Result(0L, Stop.CANCELLED)
    }

    /**
     * Copies [input] into [output], stopping at the first rule that says stop.
     *
     * [jobBytesBefore] is what the job already holds, so the job cap spans pages. [deadlineAtMs] is an
     * absolute time on the same clock as [nowMs]; null means no deadline. A deadline already in the
     * past stops before anything is read.
     */
    fun copyCapped(
        input: InputStream,
        output: OutputStream,
        jobBytesBefore: Long,
        cancelled: () -> Boolean,
        deadlineAtMs: Long?,
        nowMs: () -> Long,
        pageCapBytes: Long = ScanBounds.MAX_PAGE_BYTES,
        jobCapBytes: Long = ScanBounds.MAX_JOB_BYTES
    ): Result {
        val buffer = ByteArray(CHUNK_BYTES)
        var pageBytes = 0L
        var jobBytes = jobBytesBefore
        while (true) {
            if (cancelled()) return Result(pageBytes, Stop.CANCELLED)
            if (deadlineAtMs != null && nowMs() >= deadlineAtMs) return Result(pageBytes, Stop.TIMEOUT)
            val read = input.read(buffer)
            if (read < 0) return Result(pageBytes, Stop.DONE)
            if (!ScanBounds.chunkAllowed(read, pageBytes, jobBytes, pageCapBytes, jobCapBytes)) {
                return Result(pageBytes, Stop.TOO_LARGE)
            }
            output.write(buffer, 0, read)
            pageBytes += read
            jobBytes += read
        }
    }
}
