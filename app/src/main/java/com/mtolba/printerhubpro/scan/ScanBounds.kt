package com.mtolba.printerhubpro.scan

/**
 * 16a item 2: the limits the scan path has to enforce, as pure decisions.
 *
 * Nothing in the scan path was bounded. A broken scanner could fill the cache page by page, a single
 * JPEG could decode to a bitmap large enough to kill the process, and a DPI the scanner never offered
 * was passed straight through. These are the decisions, kept free of Android so they can be tested;
 * the transport only has to call them.
 */
object ScanBounds {

    /** One page may not exceed this, whatever the scanner claims to be sending. */
    const val MAX_PAGE_BYTES: Long = 32L * 1024 * 1024

    /** A whole job may not exceed this, so a stuck scanner cannot fill the cache. */
    const val MAX_JOB_BYTES: Long = 256L * 1024 * 1024

    /** Decoding above this many pixels is refused: a small JPEG can declare an enormous canvas. */
    const val MAX_DECODE_PIXELS: Long = 40_000_000L

    /** eSCL resolutions we are willing to ask for, in DPI. */
    private val ALLOWED_DPI = listOf(75, 100, 150, 200, 300, 400, 600, 1200)

    /**
     * The DPI to actually request. When the scanner lists its resolutions, the request must be one of
     * them; when it lists none, the request is clamped to the nearest supported value instead of being
     * sent unchecked.
     */
    fun resolveDpi(requestedDpi: Int, offeredDpi: List<Int>): Int? {
        val wanted = requestedDpi.coerceIn(75, 1200)
        if (offeredDpi.isNotEmpty()) {
            return offeredDpi.filter { it > 0 }.minByOrNull { kotlin.math.abs(it - wanted) }
        }
        return ALLOWED_DPI.minByOrNull { kotlin.math.abs(it - wanted) }
    }

    /** True when a page of [incomingBytes] may still be written, given what the job already holds. */
    fun pageAllowed(incomingBytes: Long, jobBytesSoFar: Long): Boolean =
        incomingBytes in 0..MAX_PAGE_BYTES && jobBytesSoFar + incomingBytes <= MAX_JOB_BYTES

    /** True when a declared bitmap size is small enough to decode. */
    fun decodeAllowed(widthPx: Int, heightPx: Int): Boolean {
        if (widthPx <= 0 || heightPx <= 0) return false
        return widthPx.toLong() * heightPx.toLong() <= MAX_DECODE_PIXELS
    }

    /** True when the job has run past its deadline; the caller cancels rather than looping on. */
    fun deadlinePassed(startedAtMs: Long, nowMs: Long, budgetMs: Long): Boolean =
        budgetMs > 0 && nowMs - startedAtMs >= budgetMs
}
