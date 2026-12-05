package com.mtolba.printerhubpro.testpage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.flutter.ModelProfilesCatalog
import com.mtolba.printerhubpro.flutter.PrinterVisualProfileBuilder
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * Orchestrates the branded test-page pipeline:
 *  1. resolve the printer image through the CANONICAL
 *     [PrinterVisualProfileBuilder] (cached file → download → source badges),
 *  2. build the honest [TestPageData] for the requested variant,
 *  3. render a real A4 PDF into cacheDir/test_page,
 *  4. optionally rasterize page 1 with PdfRenderer for the Flutter preview.
 *
 * Submission itself is NOT done here — callers pass the produced file into the
 * existing canonical repository entry (submitPrint → buildCanonicalPrintPlan →
 * submitCanonicalPrintPlan) so the duplicate-submission guard, job tracking and
 * truthful states all apply (RELIABILITY_REPORT ownership matrix).
 */
object TestPageGenerator {

    const val OUTPUT_DIR_NAME = "test_page"
    private const val PREVIEW_TARGET_WIDTH = 1000

    data class Generated(
        val pdfFile: File,
        val pageCount: Int,
        val printerName: String,
        val isColorRender: Boolean,
        val imageSource: String,
        /** PNG bytes of page 1; null when the caller did not ask for a preview. */
        val previewPngBytes: ByteArray?
    )

    /** Full pipeline with preview rasterization (channel: generateTestPagePreview). */
    fun generateWithPreview(
        context: Context,
        printer: PrinterDevice,
        variant: TestPageVariant,
        appVersion: String,
        knowledgeCatalog: PrinterKnowledgeCatalog?,
        profilesCatalog: ModelProfilesCatalog,
        /** This printer's jobs from the app's own log; null = not loaded. */
        recentJobs: List<PrintJob>? = null
    ): Generated {
        return generate(
            context, printer, variant, appVersion, knowledgeCatalog, profilesCatalog,
            recentJobs = recentJobs, withPreview = true
        )
    }

    /** PDF only (channel: printBrandedTestPage — the PDF is what gets printed). */
    fun generatePdfOnly(
        context: Context,
        printer: PrinterDevice,
        variant: TestPageVariant,
        appVersion: String,
        knowledgeCatalog: PrinterKnowledgeCatalog?,
        profilesCatalog: ModelProfilesCatalog,
        /** This printer's jobs from the app's own log; null = not loaded. */
        recentJobs: List<PrintJob>? = null
    ): Generated {
        return generate(
            context, printer, variant, appVersion, knowledgeCatalog, profilesCatalog,
            recentJobs = recentJobs, withPreview = false
        )
    }

    private fun generate(
        context: Context,
        printer: PrinterDevice,
        variant: TestPageVariant,
        appVersion: String,
        knowledgeCatalog: PrinterKnowledgeCatalog?,
        profilesCatalog: ModelProfilesCatalog,
        recentJobs: List<PrintJob>?,
        withPreview: Boolean
    ): Generated {
        val imageData = resolveImageData(context, printer, knowledgeCatalog, profilesCatalog)
        val generatedAt = System.currentTimeMillis()
        val data = TestPageDataBuilder.build(
            variant, printer, imageData, appVersion, generatedAt, jobHistory = recentJobs
        )

        val dir = File(context.cacheDir, OUTPUT_DIR_NAME).apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(generatedAt))
        val safeId = printer.id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
        val pdfFile = File(dir, "tolba_test_${safeId}_${variant.name.lowercase(Locale.US)}_$stamp.pdf")

        val pageCount = TestPagePdfRenderer.render(context, data, pdfFile)
        if (!pdfFile.exists() || pdfFile.length() <= 0) {
            error("TEST_PAGE_RENDER_FAILED: PDF was not produced")
        }

        val preview = if (withPreview) {
            renderFirstPagePng(pdfFile, PREVIEW_TARGET_WIDTH)
        } else {
            null
        }

        return Generated(
            pdfFile = pdfFile,
            pageCount = pageCount,
            printerName = data.printerName,
            isColorRender = data.isColorRender,
            imageSource = data.image.source,
            previewPngBytes = preview
        )
    }

    /**
     * Image resolution goes through the canonical PVI builder so the registry
     * (`pvi_image_registry`), the cache (`filesDir/printer_images`) and the
     * source badges stay identical to the visual-profile flow. Only a CONFIRMED
     * local file is embedded; source "none" ⇒ no image, never a near-model.
     */
    private fun resolveImageData(
        context: Context,
        printer: PrinterDevice,
        knowledgeCatalog: PrinterKnowledgeCatalog?,
        profilesCatalog: ModelProfilesCatalog
    ): TestPageImageData {
        val profile = PrinterVisualProfileBuilder.build(
            context = context,
            printer = printer,
            knowledgeCatalog = knowledgeCatalog,
            profilesCatalog = profilesCatalog
        )
        if (profile["ok"] != true) return TestPageImageData.NONE
        val image = profile["image"] as? Map<*, *> ?: return TestPageImageData.NONE
        val localPath = (image["localPath"] as? String)?.trim().orEmpty()
        if (localPath.isBlank() || !File(localPath).isFile) return TestPageImageData.NONE
        val source = (image["source"] as? String)?.trim().orEmpty().ifBlank { "none" }
        return TestPageImageData(
            localPath = localPath,
            source = source,
            isRepresentative = image["isRepresentative"] == true || source == "representative"
        )
    }

    /** Page 1 → PNG via PdfRenderer (real rasterization, width-capped). */
    private fun renderFirstPagePng(pdfFile: File, maxWidthPx: Int): ByteArray? {
        return runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return@use null
                    renderer.openPage(0).use { page ->
                        val pageWidth = max(page.width, 1)
                        val scale = maxWidthPx.toFloat() / pageWidth
                        val width = pageWidth.coerceAtMost(maxWidthPx)
                        val height = max((page.height * scale).toInt(), 1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap.compressToBytes()
                    }
                }
            }
        }.getOrNull()
    }

    private fun Bitmap.compressToBytes(): ByteArray? {
        val bytes = java.io.ByteArrayOutputStream()
        val ok = compress(Bitmap.CompressFormat.PNG, 100, bytes)
        recycle()
        return if (ok) bytes.toByteArray() else null
    }
}
