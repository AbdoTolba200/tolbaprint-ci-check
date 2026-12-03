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

    /** Stretches grey levels so the paper (the [whitePercentile] level) becomes 255. Input and output are 0..255. */
    fun whitePointStretch(gray: IntArray, whitePercentile: Float = 0.95f): IntArray {
        if (gray.isEmpty()) return gray
        val sorted = gray.sorted()
        val white = sorted[((sorted.size - 1) * whitePercentile).toInt()].coerceAtLeast(1)
        return IntArray(gray.size) { (gray[it] * 255 / white).coerceIn(0, 255) }
    }

    private fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
}
