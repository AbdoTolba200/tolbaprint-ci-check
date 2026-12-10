package com.mtolba.printerhubpro.printing

/**
 * Spec 8.11 / 8.20: a page rotated in the preview has to be rotated in the document that is printed,
 * otherwise the control is decoration. This is the pure half of that feature: quarter turns in,
 * geometry out. The adapter does the drawing and this decides what "rotated" means, so the rule can
 * be tested on the JVM without a device.
 *
 * Turns are counted clockwise: 0 is the page as it came, 1 is a quarter turn clockwise, 2 is upside
 * down, 3 is a quarter turn anticlockwise. Values outside 0..3 are folded rather than refused,
 * because the caller is a UI counter and a counter wraps.
 */
object PageRotation {
    const val NONE = 0

    /** Folds any whole number of quarter turns into 0..3, so -1 reads as three turns anticlockwise. */
    fun normalize(quarterTurns: Int): Int = ((quarterTurns % 4) + 4) % 4

    /** The clockwise angle in degrees for [quarterTurns], after normalising. */
    fun degrees(quarterTurns: Int): Int = normalize(quarterTurns) * 90

    /**
     * Spec 9.1: the degrees a print payload carries for a rotation the preview asked for. Whole
     * quarter turns only, folded into 0..359 clockwise, so a counter that wraps after a full circle
     * still sends a printable angle. A value that is not a quarter turn is refused instead of
     * rounded: a rotation that quietly becomes another angle is a lie about the page.
     */
    fun payloadDegrees(previewDegrees: Int): Int {
        // 50.85: a key, not a sentence. This object stays pure so the JVM tests can run it, so the value
        // goes to the caller's log line rather than an Android log here, and the screen words the key.
        require(previewDegrees % 90 == 0) { "ROTATION_NOT_A_QUARTER_TURN" }
        return degrees(previewDegrees / 90)
    }

    /** True when the turn puts the page's long side where its short side was. */
    fun swapsSides(quarterTurns: Int): Boolean {
        val turns = normalize(quarterTurns)
        return turns == 1 || turns == 3
    }

    /** The page's size after the turn: the sides swap for a quarter turn and stay for a half turn. */
    fun rotatedSize(widthPt: Int, heightPt: Int, quarterTurns: Int): Pair<Int, Int> =
        if (swapsSides(quarterTurns)) heightPt to widthPt else widthPt to heightPt

    /**
     * Cleans a page map before it is used: keys are 1-based page numbers, values are quarter turns.
     * Entries that would change nothing (page 0 or below, a turn that normalises to zero) are dropped,
     * so "are there any rotations at all" is one cheap check and a no-op entry never disables the
     * straight-copy path for a document nobody rotated.
     */
    fun normalizeAll(rotations: Map<Int, Int>): Map<Int, Int> {
        if (rotations.isEmpty()) return emptyMap()
        val cleaned = LinkedHashMap<Int, Int>(rotations.size)
        for ((page, turns) in rotations) {
            if (page < 1) continue
            val normalized = normalize(turns)
            if (normalized == NONE) continue
            cleaned[page] = normalized
        }
        return cleaned
    }

    /**
     * How a canvas has to be moved so that drawing a [widthPt] x [heightPt] page upright lands it turned by
     * [quarterTurns] on a page of [rotatedSize]: first translate by (x, y), then rotate by the angle. Returned as
     * (translateX, translateY, degrees). Canvas order is: translate, then rotate, then draw.
     */
    fun canvasTransform(widthPt: Int, heightPt: Int, quarterTurns: Int): Triple<Float, Float, Float> =
        when (normalize(quarterTurns)) {
            1 -> Triple(heightPt.toFloat(), 0f, 90f)
            2 -> Triple(widthPt.toFloat(), heightPt.toFloat(), 180f)
            3 -> Triple(0f, widthPt.toFloat(), 270f)
            else -> Triple(0f, 0f, 0f)
        }

    /** Where the point (x, y) of the upright page ends up on the turned page. The same move as [canvasTransform]. */
    fun transformPoint(x: Float, y: Float, widthPt: Int, heightPt: Int, quarterTurns: Int): Pair<Float, Float> =
        when (normalize(quarterTurns)) {
            1 -> (heightPt - y) to x
            2 -> (widthPt - x) to (heightPt - y)
            3 -> y to (widthPt - x)
            else -> x to y
        }

    /** The turn for [pageNumber], or [NONE] when that page was left as it is. */
    fun turnFor(pageNumber: Int, rotations: Map<Int, Int>): Int = rotations[pageNumber] ?: NONE
}

