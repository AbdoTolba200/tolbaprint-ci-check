package com.mtolba.printerhubpro.ocr

/** A rectangle inside the photo, as fractions 0..1 of its width and height. */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val valid: Boolean
        get() = left >= 0f && top >= 0f && right <= 1f && bottom <= 1f && right > left && bottom > top
    val area: Float get() = (right - left) * (bottom - top)
}

data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Spec 52.1: OCR runs on the printer screen only, so the crop comes before the read. */
object ScreenCrop {
    /** A crop smaller than this share of the photo cannot hold a readable screen. */
    const val MIN_AREA = 0.02f

    /** Null when there is no usable crop: the caller must ask for one, never read the whole frame. */
    fun toPixels(width: Int, height: Int, rect: NormRect?): PixelRect? {
        if (rect == null || !rect.valid || rect.area < MIN_AREA || width <= 0 || height <= 0) return null
        return PixelRect(
            (rect.left * width).toInt(),
            (rect.top * height).toInt(),
            (rect.right * width).toInt().coerceAtMost(width),
            (rect.bottom * height).toInt().coerceAtMost(height)
        )
    }
}

/** What the OCR engine returned for the cropped area. [cropped] says the crop really was applied. */
data class OcrRead(val text: String, val meanConfidence: Float?, val cropped: Boolean)
