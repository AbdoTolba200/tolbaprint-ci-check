package com.mtolba.printerhubpro.core

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor

/**
 * Phase 50b (spec 50): blank-page check. A SUGGESTION only: it never removes a
 * page by itself. Very faint content (light watermark, pale scan) can be
 * reported blank, so the UI must let the user keep any page.
 */
object BlankPageDetector {
    /** Luminance at or above this counts as paper white. */
    const val PAPER_LUMINANCE = 245
    /** A page is blank when fewer than this fraction of pixels carry ink. */
    const val MAX_INK_FRACTION = 0.0002
    const val MAX_PAGES_SCANNED = 200
    private const val RENDER_WIDTH = 400

    /** Pure decision over ARGB pixels (transparent counts as white). */
    fun isBlank(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return false // unknown is never "blank"
        var ink = 0
        for (p in pixels) {
            if (Color.alpha(p) < 16) continue
            val lum = (0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)).toInt()
            if (lum < PAPER_LUMINANCE) ink++
        }
        return ink.toDouble() / pixels.size < MAX_INK_FRACTION
    }

    /**
     * reason is ALWAYS one of: OK, NO_SOURCE, UNSUPPORTED_SOURCE, SOURCE_UNREADABLE, SCAN_FAILED.
     */
    data class ScanResult(
        val ok: Boolean,
        val reason: String,
        val scanned: Int = 0,
        /** 1-based page numbers that look blank. */
        val blankPages: List<Int> = emptyList(),
        /** False when the page cap cut the scan short. */
        val complete: Boolean = true
    )

    fun scan(resolver: ContentResolver, uri: Uri, isPdf: Boolean, isImage: Boolean): ScanResult = try {
        when {
            isPdf -> scanPdf(resolver, uri)
            isImage -> scanImage(resolver, uri)
            else -> ScanResult(false, "UNSUPPORTED_SOURCE")
        }
    } catch (t: Throwable) {
        // Stable code for the UI; the exception class goes to the log only, never to the UI.
        android.util.Log.w("BlankPageDetector", "scan failed: ${t.javaClass.simpleName}")
        ScanResult(false, "SCAN_FAILED")
    }

    private fun scanPdf(resolver: ContentResolver, uri: Uri): ScanResult {
        val pfd: ParcelFileDescriptor = resolver.openFileDescriptor(uri, "r")
            ?: return ScanResult(false, "SOURCE_UNREADABLE")
        pfd.use {
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                val limit = minOf(total, MAX_PAGES_SCANNED)
                val blank = mutableListOf<Int>()
                for (i in 0 until limit) {
                    renderer.openPage(i).use { page ->
                        val w = RENDER_WIDTH
                        val h = (RENDER_WIDTH * page.height.toDouble() / page.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(Color.WHITE) // PdfRenderer needs an opaque white base
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val px = IntArray(w * h)
                            bmp.getPixels(px, 0, w, 0, 0, w, h)
                            if (isBlank(px)) blank += i + 1
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
                return ScanResult(true, "OK", limit, blank, complete = limit == total)
            }
        }
    }

    private fun scanImage(resolver: ContentResolver, uri: Uri): ScanResult {
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return ScanResult(false, "SOURCE_UNREADABLE")
        return try {
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            ScanResult(true, "OK", 1, if (isBlank(px)) listOf(1) else emptyList())
        } finally {
            bmp.recycle()
        }
    }
}
