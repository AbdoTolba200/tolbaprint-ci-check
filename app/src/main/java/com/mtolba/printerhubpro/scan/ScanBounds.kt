package com.mtolba.printerhubpro.scan

import kotlin.math.abs
import kotlin.math.min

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

    /** 16a10: no single page may exceed this, whatever the plan says. */
    const val MAX_PAGE_BYTES_HARD: Long = 64L * 1024 * 1024

    /** Decoding above this many pixels is refused: a small JPEG can declare an enormous canvas. */
    const val MAX_DECODE_PIXELS: Long = 40_000_000L

    /**
     * A single page may not be planned above this many pixels. Same number as the decode cap for a
     * different reason: one bounds what we ask the scanner for, the other what we decode. Do not merge
     * them.
     */
    const val MAX_PAGE_PIXELS: Long = 40_000_000L

    /** What one decoded page should be scaled down to. A PDF page at 300 dpi needs no more. */
    const val TARGET_DECODE_PIXELS: Long = 16_000_000L

    /**
     * 16a7: "the scanner publishes no resolution this region can be scanned at". It is not the same
     * as an empty range, which means "the scanner published nothing" and leaves the common values
     * usable; treating the two alike planned a dpi the device had already said it would not take.
     */
    const val RANGE_NONE = "none"

    /**
     * 16a8: no scanner publishes a resolution above this. A larger number is a broken or hostile
     * device, and the candidate walk stops there instead of trusting it.
     */
    const val MAX_PUBLISHED_DPI = 9600

    /** True when [offeredRange] says no resolution at all is offered. */
    fun rangeIsNone(offeredRange: String?): Boolean =
        offeredRange?.trim()?.equals(RANGE_NONE, ignoreCase = true) == true

    /**
     * Resolutions we ask for when the scanner publishes nothing, in DPI.
     *
     * 1200 is deliberately absent. A4 at 1200 dpi is about 139 megapixels, so any pixel budget that
     * can be decoded on a phone refuses it for every paper size; advertising it only produced a
     * refusal after the paper had already been fed.
     */
    private val COMMON_DPI = listOf(75, 100, 150, 200, 300, 400, 600)

    /**
     * A4 in thousandths of an inch, derived from the eSCL size of 2480 x 3508 units so the two agree
     * exactly rather than by rounding luck.
     */
    const val A4_WIDTH_MILLI_INCH: Int = 8267
    const val A4_HEIGHT_MILLI_INCH: Int = 11693

    /**
     * eSCL publishes sizes and regions in 1/300 inch, so the factor to thousandths of an inch is
     * 10/3, not 10. Rounded to the nearest thousandth: 2480 units -> 8267, 3508 units -> 11693.
     */
    fun fromEsclUnits(units: Int): Int = if (units <= 0) 0 else (units * 10 + 1) / 3

    /** The DPI to ask for, and what the user asked for when those differ. */
    data class DpiChoice(val dpi: Int, val adjustedFrom: Int?) {
        val adjusted: Boolean get() = adjustedFrom != null
    }

    /** A published eSCL ResolutionRange: min, max and the step between offered values. */
    data class ResolutionRange(val min: Int, val max: Int, val step: Int) {
        fun values(): List<Int> {
            if (min <= 0 || max < min || step <= 0) return emptyList()
            val out = ArrayList<Int>()
            var value = min
            while (value <= max) {
                out.add(value)
                value += step
            }
            return out
        }

        /** The largest offered value at or below [requested], never below [min]. */
        fun clamp(requested: Int): Int {
            if (requested <= min) return min
            if (requested >= max) return min + (max - min) / step * step
            return min + (requested - min) / step * step
        }
    }

    /**
     * Reads a published resolution range. Accepts "min-max", "min-max-step" and "min-max/step"; the
     * third field is the step and defaults to 1.
     */
    fun parseResolutionRange(text: String?): ResolutionRange? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val parts = raw.replace('/', '-').replace(':', '-')
            .split("-", "–", "to").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size !in 2..3) return null
        val min = parts[0].toIntOrNull() ?: return null
        val max = parts[1].toIntOrNull() ?: return null
        val step = if (parts.size == 3) (parts[2].toIntOrNull() ?: return null) else 1
        if (min <= 0 || max < min || step <= 0) return null
        return ResolutionRange(min, max, step)
    }

    sealed class Plan {
        /** Ask the scanner for [dpi]. [adjustedFrom] is set when that is not what the user asked for. */
        data class Approved(
            val dpi: Int,
            val pixels: Long,
            val adjustedFrom: Int? = null
        ) : Plan()

        /**
         * Do not scan: this combination cannot produce a usable page. Nothing has moved yet.
         * [suggestedDpi] is always null now: when a lower dpi fits, the plan approves it with
         * [Approved.adjustedFrom] set instead of refusing.
         */
        data class Refused(val reason: String, val suggestedDpi: Int? = null) : Plan()
    }

    /**
     * The single place DPI is decided. It is never refused here and snapped there: one call answers
     * both questions, so the plan and the request cannot disagree.
     *
     * [offeredDpi] is the scanner's own list when it publishes one; [offeredRange] is a published
     * range, with an optional step. With neither, the user's value is used only when it is one of the
     * common values, otherwise 300 with [DpiChoice.adjustedFrom] saying what was asked for.
     *
     * [offeredRange] of [RANGE_NONE] is "nothing offered", which this function cannot express as a
     * choice; [planPage] refuses it before calling here.
     *
     * Never returns null: every input has an answer.
     */
    fun planDpi(
        requestedDpi: Int,
        offeredDpi: List<Int> = emptyList(),
        offeredRange: String? = null
    ): DpiChoice {
        val listed = offeredDpi.filter { it > 0 }
        if (listed.isNotEmpty()) {
            // Nearest wins, and on a tie the lower value wins: a smaller page decodes faster.
            val best = listed.minWithOrNull(compareBy({ abs(it - requestedDpi) }, { it })) ?: requestedDpi
            return DpiChoice(best, if (best == requestedDpi) null else requestedDpi)
        }
        parseResolutionRange(offeredRange)?.let { range ->
            val snapped = range.clamp(requestedDpi)
            return DpiChoice(snapped, if (snapped == requestedDpi) null else requestedDpi)
        }
        val dpi = if (requestedDpi in COMMON_DPI) requestedDpi else 300
        return DpiChoice(dpi, if (dpi == requestedDpi) null else requestedDpi)
    }

    /**
     * Pixel cost of one page at [dpi], from the scan region in thousandths of an inch. A4 is
     * 8267 x 11693 thousandths of an inch.
     */
    fun pixelsForPage(regionWidthMilliInch: Int, regionHeightMilliInch: Int, dpi: Int): Long {
        if (regionWidthMilliInch <= 0 || regionHeightMilliInch <= 0 || dpi <= 0) return 0
        val width = regionWidthMilliInch.toLong() * dpi / 1000
        val height = regionHeightMilliInch.toLong() * dpi / 1000
        return width * height
    }

    /**
     * Decides the dpi before any paper moves: the planned value if the page fits the pixel budget,
     * otherwise a refusal naming the highest dpi that does.
     *
     * A suggestion is always a value this same call would approve, and always a value the scanner
     * actually offers: offered values when a list exists, step-aligned values inside the range when a
     * range exists.
     */
    fun planPage(
        requestedDpi: Int,
        offeredDpi: List<Int> = emptyList(),
        offeredRange: String? = null,
        regionWidthMilliInch: Int = A4_WIDTH_MILLI_INCH,
        regionHeightMilliInch: Int = A4_HEIGHT_MILLI_INCH
    ): Plan {
        // 16a7: nothing offered is a refusal, not an unconstrained choice. This has to be decided
        // before planDpi, which cannot refuse and would fall back to the common values.
        if (offeredDpi.none { it > 0 } && rangeIsNone(offeredRange)) {
            // suggestedDpi stays null: there is no dpi this scanner offers, so there is none to suggest.
            return Plan.Refused("DPI_NOT_OFFERED_FOR_REGION", suggestedDpi = null)
        }
        val snapped = planDpi(requestedDpi, offeredDpi, offeredRange).dpi
        val snappedPixels = pixelsForPage(regionWidthMilliInch, regionHeightMilliInch, snapped)
        if (snappedPixels in 1..MAX_PAGE_PIXELS) {
            return Plan.Approved(snapped, snappedPixels, if (snapped == requestedDpi) null else requestedDpi)
        }
        // The requested dpi does not fit. Take the nearest offered dpi that does, and say what was asked
        // for; refusing here would only make the user pick the same lower value by hand.
        val fitting = candidateDpis(offeredDpi, offeredRange)
            .filter { pixelsForPage(regionWidthMilliInch, regionHeightMilliInch, it) in 1..MAX_PAGE_PIXELS }
        if (fitting.isEmpty()) {
            // Nothing the scanner offers fits. If even the lowest common dpi would fit, the region is
            // fine and the scanner is the problem; if not, the region itself is too large.
            val regionFits = pixelsForPage(regionWidthMilliInch, regionHeightMilliInch, COMMON_DPI.first()) in 1..MAX_PAGE_PIXELS
            return Plan.Refused(if (regionFits) "DPI_NOT_OFFERED_FOR_REGION" else "REGION_TOO_LARGE")
        }
        val chosen = fitting.minWithOrNull(compareBy({ abs(it - requestedDpi) }, { it })) ?: snapped
        return Plan.Approved(
            chosen,
            pixelsForPage(regionWidthMilliInch, regionHeightMilliInch, chosen),
            if (chosen == requestedDpi) null else requestedDpi
        )
    }

    /**
     * The dpis this scanner offers, highest first. Never a value it does not offer: an unstepped range
     * falls back to the common values inside it, because planning 593 dpi would be a number nobody
     * asked for.
     */
    private fun candidateDpis(offeredDpi: List<Int>, offeredRange: String?): List<Int> {
        val listed = offeredDpi.filter { it > 0 }.distinct()
        if (listed.isNotEmpty()) return listed.sortedDescending()
        if (rangeIsNone(offeredRange)) return emptyList()
        parseResolutionRange(offeredRange)?.let { range ->
            val pool = if (range.step == 1) {
                COMMON_DPI.filter { it in range.min..range.max } + range.min
            } else {
                range.values()
            }
            return pool.distinct().sortedDescending()
        }
        return COMMON_DPI.sortedDescending()
    }

    /**
     * The sampling factor to decode with. Never decode at full size: 4 bytes a pixel at 40 MP is
     * 160 MB for one bitmap. This returns the power-of-two sample factor that lands at or under
     * [TARGET_DECODE_PIXELS].
     *
     * [decodeAllowed] must always run first, on the declared width and height: a bitmap too large to
     * decode is refused outright, not sampled down.
     */
    fun inSampleSizeFor(widthPx: Int, heightPx: Int, targetPixels: Long = TARGET_DECODE_PIXELS): Int {
        if (widthPx <= 0 || heightPx <= 0) return 1
        var sample = 1
        while (widthPx.toLong() / sample * (heightPx.toLong() / sample) > targetPixels && sample < 16) {
            sample *= 2
        }
        return sample
    }

    /**
     * 16a10: the page cap for a planned page. A 600 dpi colour A4 page is about 25 MB, so a flat 32 MB
     * cap sat close to the top end of what a real scanner sends. The cap grows with the planned pixels
     * at about a byte a pixel, with the 32 MB floor and the [MAX_PAGE_BYTES_HARD] ceiling.
     *
     * 16a11: a byte a pixel, not half a byte. At half a byte every realistic plan stayed under the
     * 32 MB floor, so the cap never actually moved: A4 at 600 dpi is 35 megapixels and half of that is
     * 17 MB, still below the floor.
     */
    fun pageCapBytes(plannedPixels: Long): Long =
        minOf(MAX_PAGE_BYTES_HARD, maxOf(MAX_PAGE_BYTES, plannedPixels))

    /** True when a page of [incomingBytes] may still be written, given what the job already holds. */
    fun pageAllowed(incomingBytes: Long, jobBytesSoFar: Long): Boolean =
        incomingBytes in 0..MAX_PAGE_BYTES && jobBytesSoFar + incomingBytes <= MAX_JOB_BYTES

    /**
     * The cap the copy loop must use: called per chunk, with what has already been written for this
     * page and for the job. Content-Length is absent on chunked replies and can lie, so the only cap
     * that is real is one counted while copying.
     */
    fun chunkAllowed(
        chunkBytes: Int,
        pageBytesSoFar: Long,
        jobBytesSoFar: Long,
        pageCapBytes: Long = MAX_PAGE_BYTES,
        jobCapBytes: Long = MAX_JOB_BYTES
    ): Boolean {
        if (chunkBytes < 0) return false
        val page = pageBytesSoFar + chunkBytes
        val job = jobBytesSoFar + chunkBytes
        return page <= pageCapBytes && job <= jobCapBytes
    }

    /**
     * 16a11: what to say about a page whose header has been read. A non-positive size means the header
     * could not be read at all, which is a PDF failure; a positive size over the decode cap is
     * [SCAN_TOO_LARGE]. Null means the page may be decoded.
     */
    fun decodeVerdict(widthPx: Int, heightPx: Int): String? = when {
        widthPx <= 0 || heightPx <= 0 -> "PDF_ASSEMBLY_FAILED"
        !decodeAllowed(widthPx, heightPx) -> "SCAN_TOO_LARGE"
        else -> null
    }

    /** True when a declared bitmap size is small enough to decode. Run this before [inSampleSizeFor]. */
    fun decodeAllowed(widthPx: Int, heightPx: Int): Boolean {
        if (widthPx <= 0 || heightPx <= 0) return false
        return widthPx.toLong() * heightPx.toLong() <= MAX_DECODE_PIXELS
    }

    /**
     * The PDF page size in points, from the scan region. Never from the decoded bitmap: at sample 2
     * that is half size, and the page would come out half A4.
     */
    fun pdfPageSizePoints(regionWidthMilliInch: Int, regionHeightMilliInch: Int): Pair<Int, Int> =
        (regionWidthMilliInch * 72 / 1000) to (regionHeightMilliInch * 72 / 1000)

    /**
     * PDF page size in points from pixel bounds that were taken BEFORE sampling down. Pass the
     * declared (or planned) bounds, never the decoded bitmap's.
     */
    fun pdfPageSizePointsFromPixels(widthPx: Int, heightPx: Int, dpi: Int): Pair<Int, Int> =
        if (widthPx <= 0 || heightPx <= 0 || dpi <= 0) {
            0 to 0
        } else {
            (widthPx.toLong() * 72 / dpi).toInt() to (heightPx.toLong() * 72 / dpi).toInt()
        }

    /** The job deadline: 60 s plus 20 s a page, never more than 15 minutes. */
    fun deadlineBudgetMs(pages: Int): Long =
        min(15L * 60_000L, 60_000L + 20_000L * pages.coerceAtLeast(1))

    /** True when the job has run past its deadline. A budget of zero or less is already spent. */
    fun deadlinePassed(startedAtMs: Long, nowMs: Long, budgetMs: Long): Boolean =
        budgetMs <= 0 || nowMs - startedAtMs >= budgetMs
}
