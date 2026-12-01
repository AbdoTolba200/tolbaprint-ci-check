package com.mtolba.printerhubpro.printing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.File
import java.util.UUID

/**
 * Phase 52b2: on-device HEIC/HEIF/AVIF to JPEG so a camera photo shared from a
 * phone prints instead of being refused. The converted JPEG is what gets
 * printed. Cost: JPEG re-compression (small quality loss), EXIF/metadata are
 * dropped, and the result is not byte-identical to the original. Needs a device
 * with a HEIC decoder (Android 9+; AVIF needs Android 12+).
 */
object HeicToJpegConverter {
    const val MAX_SIDE_PX = 4096
    const val JPEG_QUALITY = 92

    data class Result(val ok: Boolean, val file: File? = null, val reason: String = "")

    /** Power-of-two sample size so the longest side ends up at or under [maxSide]. */
    fun sampleSizeFor(width: Int, height: Int, maxSide: Int = MAX_SIDE_PX): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest > maxSide && sample < 64) {
            sample *= 2
            longest = (longest + 1) / 2
        }
        return sample
    }

    fun convert(context: Context, source: Uri, outputDir: File): Result {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return Result(false, reason = "ANDROID_9_REQUIRED")
        var bitmap: Bitmap? = null
        return try {
            val src = ImageDecoder.createSource(context.contentResolver, source)
            bitmap = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                // Software bitmap so it can be compressed; ImageDecoder also applies EXIF orientation.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sampleSizeFor(info.size.width, info.size.height))
            }
            outputDir.mkdirs()
            val out = File(outputDir, "converted_${UUID.randomUUID()}.jpg")
            val written = out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            if (!written || out.length() <= 0L) {
                out.delete()
                Result(false, reason = "JPEG_ENCODE_FAILED")
            } else {
                Result(true, out, "CONVERTED")
            }
        } catch (t: Throwable) {
            Result(false, reason = t.javaClass.simpleName.uppercase())
        } finally {
            bitmap?.recycle()
        }
    }
}
