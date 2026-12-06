package com.mtolba.printerhubpro.camera

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

data class Pt(val x: Float, val y: Float)

/** Pure geometry and tone helpers for the camera scan. Pixel work on a real bitmap happens in the caller. */
object PageCleanup {
    /** Orders four corners as top-left, top-right, bottom-right, bottom-left, or null when there are not four. */
    fun orderCorners(corners: List<Pt>): List<Pt>? {
        if (corners.size != 4) return null
        val bySum = corners.sortedBy { it.x + it.y }
        val tl = bySum.first()
        val br = bySum.last()
        val rest = corners.filter { it !== tl && it !== br }
        if (rest.size != 2) return null
        val tr = rest.minByOrNull { it.y - it.x }!!
        val bl = rest.first { it !== tr }
        return listOf(tl, tr, br, bl)
    }

    /** Output size of the flattened page: the longer of each pair of opposite edges. Null for a degenerate quad. */
    fun outputSize(ordered: List<Pt>): Pair<Int, Int>? {
        if (ordered.size != 4) return null
        val w = max(dist(ordered[0], ordered[1]), dist(ordered[3], ordered[2]))
        val h = max(dist(ordered[0], ordered[3]), dist(ordered[1], ordered[2]))
        if (w < 1f || h < 1f) return null
        return Pair(w.roundToInt(), h.roundToInt())
    }

    /**
     * The grey level the paper sits at: the [whitePercentile] percentile of the page's grey levels,
     * never below 1 so a black frame cannot divide by zero.
     *
     * The caller that stretches a colour page scales every channel by this one level rather than
     * calling [whitePointStretch] on it, so a page and its grey preview are whitened by the same
     * decision instead of two that could drift.
     */
    fun whiteLevel(gray: IntArray, whitePercentile: Float = 0.95f): Int {
        if (gray.isEmpty()) return 255
        val sorted = gray.sorted()
        return sorted[((sorted.size - 1) * whitePercentile).toInt()].coerceAtLeast(1)
    }

    /** Stretches grey levels so the paper (the [whitePercentile] level) becomes 255. Input and output are 0..255. */
    fun whitePointStretch(gray: IntArray, whitePercentile: Float = 0.95f): IntArray {
        if (gray.isEmpty()) return gray
        val white = whiteLevel(gray, whitePercentile)
        return IntArray(gray.size) { (gray[it] * 255 / white).coerceIn(0, 255) }
    }

    /** Where a page's four corners are and what size it flattens to. */
    data class Correction(val corners: List<Pt>, val width: Int, val height: Int)

    /**
     * 52.25: the correction the camera-copy fallback applies to every page it captures.
     *
     * The fallback is the app's own CameraX multi-page copy, which runs when the platform document
     * scanner is not available. It has no edge detection on a live frame yet - that check is
     * @Ignore in Row52_25AutoCropPerspectiveLightingTest and listed on ROW_PDF_ARABIC_DEVICE_STAGE.md
     * - so a page with no detected corners is the whole frame: it is corrected as framed, never
     * cropped to a guess. When detection does feed four corners in, they are ordered and the output
     * size is the longer of each pair of opposite edges.
     */
    fun correction(width: Int, height: Int, corners: List<Pt>?): Correction {
        val frame = listOf(
            Pt(0f, 0f),
            Pt(width.toFloat(), 0f),
            Pt(width.toFloat(), height.toFloat()),
            Pt(0f, height.toFloat())
        )
        val ordered = corners?.let { orderCorners(it) } ?: frame
        val size = outputSize(ordered) ?: return Correction(frame, width, height)
        return Correction(ordered, size.first, size.second)
    }

    private fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
}
