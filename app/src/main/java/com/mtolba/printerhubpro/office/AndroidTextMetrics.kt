package com.mtolba.printerhubpro.office

import android.graphics.Paint
import android.graphics.Typeface

/**
 * Measures text with the same text stack that will paint it.
 *
 * This is the only place in the Office package that knows how wide a string is. The plan asks, the
 * platform answers, so a column that fits in the plan fits on the paper: a separate estimate here
 * would be a second opinion about the same string, and the two would drift apart at the first
 * unusual font or the first line of Arabic.
 *
 * A PDF page is measured in points and the canvas draws in those points, so a text size in points
 * is used unchanged.
 */
class AndroidTextMetrics(private val typeface: Typeface) : TextMetrics {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bold: Typeface? = null
    private var italic: Typeface? = null

    override fun widthPt(text: String, sizePt: Float, bold: Boolean): Float {
        paint.textSize = sizePt
        paint.typeface = if (bold) boldFace() else typeface
        return paint.measureText(text)
    }

    override fun lineHeightPt(sizePt: Float): Float {
        paint.textSize = sizePt
        paint.typeface = typeface
        val metrics = paint.fontMetrics
        return metrics.descent - metrics.ascent + metrics.leading
    }

    private fun boldFace(): Typeface = bold ?: Typeface.create(typeface, Typeface.BOLD).also { bold = it }

    /** Kept for the painter, which needs the same faces the measurements came from. */
    fun italicFace(): Typeface = italic ?: Typeface.create(typeface, Typeface.ITALIC).also { italic = it }
}
