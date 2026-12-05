package com.mtolba.printerhubpro.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File

/**
 * Makes a camera-app photo safe for the rest of the app (row 52.3 first, the photo the screen
 * reader starts from; the model-from-photo rows use the same file): rotated upright
 * the way the camera recorded it, and no larger than [MAX_SIDE] px on the long side.
 * The file is rewritten in place as a JPEG, so the path the host returns is the path
 * a later text reader opens, with no EXIF dependency left.
 */
object StillPhoto {
    const val MAX_SIDE = 2560

    data class Saved(val width: Int, val height: Int, val byteSize: Long)

    /** Smallest power of two that brings the long side to [maxSide] or less. */
    fun sampleSize(width: Int, height: Int, maxSide: Int = MAX_SIDE): Int {
        require(width > 0 && height > 0 && maxSide > 0) { "empty image" }
        val longest = maxOf(width, height)
        var sample = 1
        while (longest / sample > maxSide) sample *= 2
        return sample
    }

    /** EXIF orientation tag to clockwise degrees; flips are not produced by a rear camera. */
    fun rotationDegrees(exifOrientation: Int): Int = when (exifOrientation) {
        3 -> 180
        6 -> 90
        8 -> 270
        else -> 0
    }

    fun normalize(file: File): Saved {
        check(file.isFile && file.length() > 0L) { "no photo file" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "not an image" }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts)
            ?: error("decode failed")
        val degrees = rotationDegrees(
            ExifInterface(file.absolutePath)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        )
        val upright: Bitmap = if (degrees == 0) decoded else {
            val m = Matrix().apply { postRotate(degrees.toFloat()) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.outputStream().use { check(upright.compress(Bitmap.CompressFormat.JPEG, 92, it)) { "encode failed" } }
            check(tmp.length() > 0L) { "empty output" }
            check(tmp.renameTo(file) || (file.delete() && tmp.renameTo(file))) { "could not replace photo" }
        } finally {
            tmp.delete()
            if (upright !== decoded) decoded.recycle()
        }
        val saved = Saved(upright.width, upright.height, file.length())
        upright.recycle()
        return saved
    }
}
