package com.mtolba.printerhubpro.printing

import kotlin.math.max

/**
 * Spec §8.2/§8.3: the one place the text-page geometry is computed.
 *
 * The print adapter draws text pages and the preview draws the same pages, so both must agree on how
 * many lines fit. They agree because both call [lineMetrics] with the same inputs. Pure Kotlin: the
 * caller measures the font ([fontSpacing] comes from a Paint at [FONT_SIZE_PT]) and hands the number in.
 */
object TextPageLayout {

    /** Text size the adapter has always drawn extracted text at. */
    const val FONT_SIZE_PT = 12f

    /** Line height is the font's own spacing times this. */
    const val LINE_SPACING = 1.15f

    /** A line is never shorter than this, whatever the font reports. */
    const val MIN_LINE_HEIGHT_PX = 14

    data class LineMetrics(val lineHeight: Int, val linesPerPage: Int)

    fun lineMetrics(pageHeight: Int, marginTop: Int, marginBottom: Int, fontSpacing: Float): LineMetrics {
        val contentHeight = max(pageHeight - marginTop - marginBottom, 1)
        val lineHeight = max((fontSpacing * LINE_SPACING).toInt(), MIN_LINE_HEIGHT_PX)
        return LineMetrics(lineHeight, max(contentHeight / lineHeight, 1))
    }
}
