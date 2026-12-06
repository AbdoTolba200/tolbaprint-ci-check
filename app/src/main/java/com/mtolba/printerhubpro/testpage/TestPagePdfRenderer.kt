package com.mtolba.printerhubpro.testpage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max

/**
 * Android-graphics renderer for the branded test/diagnostic report. Consumes
 * the pure [TestPageData] built by [TestPageDataBuilder] and draws a REAL
 * multi-page PDF (A4 at 150 dpi ≈ 1240×1754 px) via android.graphics.pdf
 * .PdfDocument, so the result is genuinely printable.
 *
 * Honesty carried into visuals:
 *  - The printer image is embedded ONLY when a confirmed local file exists;
 *    a representative source draws the "صورة تمثيلية" badge on top.
 *  - Monochrome render path desaturates the image (ColorMatrix saturation 0)
 *    so the printed report matches a mono printer's output.
 *  - Consumable bars draw ONLY for real 0..100 levels; otherwise "Not reported".
 *  - Unverified limitations are drawn as a clearly separated sub-section.
 */
class TestPagePdfRenderer private constructor(private val pdfTypeface: Typeface) {
    companion object {

    // A4 @ 150 dpi.
    const val PAGE_WIDTH = 1240
    const val PAGE_HEIGHT = 1754
    private const val MARGIN = 64f

        /** Each render owns its font; no process-global mutable paint state. */
        fun render(context: Context, data: TestPageData, output: File): Int =
            TestPagePdfRenderer(com.mtolba.printerhubpro.printing.BundledPdfTypeface.load(context))
                .renderDocument(context, data, output)
    }

    /** mm → px at 150 dpi (25.4 mm per inch). */
    private fun mm(value: Float): Float = value * 150f / 25.4f

    /** pt → px at 150 dpi (72 pt per inch). */
    private fun pt(value: Float): Float = value * 150f / 72f

    private val BRAND_BLUE = 0xFF078EFA.toInt()
    private val BRAND_PURPLE = 0xFFAD89EB.toInt()
    private val INK_DARK = 0xFF16233A.toInt()
    private val INK_MUTED = 0xFF5B6B84.toInt()
    private val HAIRLINE = 0xFFD9E2EF.toInt()
    private val WARN_BORDER = 0xFFB97C10.toInt()

    /** Renders the report and writes it to [output]; returns the page count. */
    private fun renderDocument(context: Context, data: TestPageData, output: File): Int {
        val document = PdfDocument()
        val cursor = PageCursor(document)
        val logo = loadLogo(context)

        try {
            drawHeader(cursor, data, logo)
            drawIdentity(cursor, data)
            if (data.includeCapabilities) drawCapabilities(cursor, data)
            if (data.includeConsumables) drawConsumables(cursor, data)
            if (data.includeTrays) drawTrays(cursor, data)
            if (data.includeDiagnostics) drawDiagnostics(cursor, data)
            if (data.includeJobHistory) drawJobHistory(cursor, data)
            drawVisualElements(cursor, data)
            cursor.finishAll(data)
            FileOutputStream(output).use { document.writeTo(it) }
        } finally {
            document.close()
            logo?.recycle()
        }
        return cursor.pageCount
    }

    // -------------------------------------------------------------- cursor

    /** Flows content down the page and opens fresh pages as needed. */
    private inner class PageCursor(val document: PdfDocument) {
        private val pictures = mutableListOf<Picture>()
        private var picture = Picture()
        var canvas: Canvas = picture.beginRecording(PAGE_WIDTH, PAGE_HEIGHT)
        var pageCount = 1
        var y = MARGIN

        /** Ensures [needed] px fit; opens page 2..n when they do not. */
        fun ensureSpace(needed: Float) {
            if (y + needed <= PAGE_HEIGHT - MARGIN) return
            newPage()
        }

        fun newPage() {
            pageCount++
            picture.endRecording()
            pictures.add(picture)
            picture = Picture()
            canvas = picture.beginRecording(PAGE_WIDTH, PAGE_HEIGHT)
            y = MARGIN
        }

        /** Footer + honest page numbers on every opened page, then they close on write. */
        fun finishAll(data: TestPageData) {
            picture.endRecording()
            pictures.add(picture)
            pictures.forEachIndexed { index, recorded ->
                val page = document.startPage(
                    PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, index + 1).create()
                )
                val pageCanvas = page.canvas
                pageCanvas.drawPicture(recorded)
                // Provenance on EVERY page: this report was collected by the app. The sentence is
                // [TestPageData.provenance], which is derived, so it cannot be omitted or replaced here.
                val label = "TolbaPrint · ${data.variantLabelEn} · ${data.provenance}"
                pageCanvas.drawText(label, MARGIN, PAGE_HEIGHT - MARGIN / 2f, arabicPaint(7f, INK_MUTED))
                pageCanvas.drawText(
                    "Page ${index + 1}/${pictures.size}",
                    PAGE_WIDTH - MARGIN, PAGE_HEIGHT - MARGIN / 2f,
                    textPaint(7f, INK_MUTED, alignRight = true)
                )
                document.finishPage(page)
            }
        }

        val usableWidth: Float get() = PAGE_WIDTH - 2 * MARGIN
    }

    // -------------------------------------------------------------- header

    private fun drawHeader(cursor: PageCursor, data: TestPageData, logo: Bitmap?) {
        val c = cursor.canvas
        // Brand accent bars (blue + purple) — the report's brand signature.
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        barPaint.color = BRAND_BLUE
        c.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 10f, barPaint)
        barPaint.color = BRAND_PURPLE
        c.drawRect(0f, 10f, PAGE_WIDTH.toFloat(), 16f, barPaint)
        cursor.y = 56f

        // Logo (aspect-fit into a 96px square) + wordmark.
        val logoBox = RectF(MARGIN, cursor.y, MARGIN + 96f, cursor.y + 96f)
        if (logo != null) {
            drawFittedBitmap(c, logo, logoBox, null)
        } else {
            // Honest fallback: no logo asset → plain brand chip, no fake art.
            val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BRAND_BLUE }
            c.drawRoundRect(logoBox, 20f, 20f, chip)
            c.drawText("TP", logoBox.centerX() - 22f, logoBox.centerY() + 14f, titlePaint(20f, Color.WHITE))
        }

        val textX = MARGIN + 120f
        c.drawText("TolbaPrint", textX, cursor.y + 34f, titlePaint(22f, BRAND_BLUE))
        c.drawText(
            "TolbaPrint Intelligent Printer Test & Diagnostic Report",
            textX, cursor.y + 62f, textPaint(11f, INK_DARK, bold = true)
        )
        c.drawText(
            "تقرير اختبار وتشخيص الطابعة الذكي من TolbaPrint",
            textX, cursor.y + 88f, arabicPaint(11f, INK_MUTED)
        )
        val version = if (data.appVersion.isBlank()) "app" else "v${data.appVersion}"
        val meta = "$version · ${TestPageDataBuilder.variantLabelEn(data.variant)} variant · " +
            "generated ${formatStamp(data.generatedAtMs)}"
        c.drawText(meta, textX, cursor.y + 108f, textPaint(8f, INK_MUTED))
        // Legend for the per-field source tags drawn on the data rows.
        c.drawText(
            "وسوم المصدر: الطابعة = أبلغت عنها الطابعة · التطبيق = سجّله التطبيق أو استنتجه",
            textX, cursor.y + 128f, arabicPaint(7.5f, INK_MUTED)
        )
        c.drawText(
            "Source tags: Printer = reported by the printer · App = the app's own record or inference",
            textX, cursor.y + 142f, textPaint(6.5f, INK_MUTED)
        )

        cursor.y = maxOf(logoBox.bottom, cursor.y + 150f) + 12f
        divider(cursor)
    }

    // ------------------------------------------------------------ identity

    private fun drawIdentity(cursor: PageCursor, data: TestPageData) {
        sectionTitle(cursor, "هوية الطابعة", "Printer identity")

        val image = loadPrinterImage(data.image)
        val imageBoxWidth = if (image != null) 320f else 0f
        val rowsTop = cursor.y

        // Printer image (aspect-fit, grayscale when mono render, honest badges).
        if (image != null) {
            val box = RectF(MARGIN, rowsTop, MARGIN + imageBoxWidth, rowsTop + 300f)
            if (!data.isColorRender) {
                val grayPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                }
                drawFittedBitmap(cursor.canvas, image, box, grayPaint)
            } else {
                drawFittedBitmap(cursor.canvas, image, box, null)
            }
            cursor.canvas.drawRect(box, borderPaint(HAIRLINE))
            if (data.image.isRepresentative) {
                drawBadge(cursor.canvas, box, "صورة تمثيلية", WARN_BORDER)
            } else {
                drawBadge(cursor.canvas, box, "source: ${data.image.source}", BRAND_BLUE)
            }
            if (!data.isColorRender) {
                cursor.canvas.drawText(
                    "Grayscale render (mono output)",
                    box.left, box.bottom + 18f, textPaint(8f, INK_MUTED)
                )
            }
        }

        // Identity rows: single column next to (or under) the image.
        val gridX = MARGIN + imageBoxWidth + if (image != null) 28f else 0f
        val gridWidth = PAGE_WIDTH - MARGIN - gridX
        cursor.y = rowsTop
        drawRowGrid(cursor, data.identity, gridX, gridWidth, columns = 1)

        image?.recycle()
        cursor.y = max(cursor.y, rowsTop + 300f) + 14f
        divider(cursor)
    }

    private fun drawFittedBitmap(c: Canvas, bitmap: Bitmap, box: RectF, paint: Paint?) {
        val fit = TestPageLayoutMath.fitCentered(
            bitmap.width, bitmap.height, box.left, box.top, box.width(), box.height()
        )
        if (fit.isEmpty) return
        c.drawBitmap(
            bitmap, null,
            RectF(fit.x, fit.y, fit.x + fit.width, fit.y + fit.height),
            paint ?: Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        )
    }

    private fun drawBadge(c: Canvas, box: RectF, label: String, color: Int) {
        // `this.color` — the outer `color` parameter would otherwise shadow the
        // Paint property inside `apply` (parameters are vals).
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val textPaint = textPaint(7.5f, Color.WHITE, bold = true)
        val textWidth = textPaint.measureText(label)
        val pad = 10f
        val badgeWidth = textWidth + pad * 2
        val left = box.left + 8f
        val top = box.top + 8f
        c.drawRoundRect(RectF(left, top, left + badgeWidth, top + 26f), 13f, 13f, paint)
        c.drawText(label, left + pad, top + 18f, textPaint)
    }

    // ------------------------------------------------------------ row grid

    private fun drawRowGrid(
        cursor: PageCursor,
        rows: List<TestPageRow>,
        startX: Float,
        width: Float,
        columns: Int
    ) {
        val rowHeight = 30f
        val columnCount = max(columns, 1)
        val columnWidth = width / columnCount
        val maxLines = ((PAGE_HEIGHT - MARGIN - cursor.y) / rowHeight).toInt().coerceAtLeast(0)
        val linesUsed = minOf((rows.size + columnCount - 1) / columnCount, maxLines)
        rows.forEachIndexed { index, row ->
            val column = index % columnCount
            val line = index / columnCount
            if (line >= maxLines) return@forEachIndexed
            val x = startX + column * columnWidth
            val y = cursor.y + line * rowHeight
            cursor.canvas.drawText(row.labelAr, x, y + 11f, arabicPaint(9f, INK_MUTED))
            cursor.canvas.drawText(row.valueAr, x, y + 27f, arabicPaint(10f, INK_DARK, bold = true))
            if (row.source != TestPageSource.NONE) {
                // Who produced the value, right-aligned inside the column.
                val tag = when (row.source) {
                    TestPageSource.PRINTER ->
                        "${TestPageTruth.SOURCE_PRINTER_AR} · ${TestPageTruth.SOURCE_PRINTER_EN}"
                    TestPageSource.APP ->
                        "${TestPageTruth.SOURCE_APP_AR} · ${TestPageTruth.SOURCE_APP_EN}"
                    TestPageSource.NONE -> ""
                }
                cursor.canvas.drawText(
                    tag, x + columnWidth - 16f, y + 11f,
                    arabicPaint(6.5f, BRAND_BLUE, alignRight = true)
                )
            }
        }
        cursor.y += linesUsed * rowHeight + 4f
    }

    // -------------------------------------------------------- capabilities

    private fun drawCapabilities(cursor: PageCursor, data: TestPageData) {
        sectionTitle(cursor, "المميزات المُبلَّغة", "Reported capabilities")
        drawRowGrid(cursor, data.capabilities, MARGIN, cursor.usableWidth, columns = 2)
        divider(cursor)
    }

    // ---------------------------------------------------------- consumables

    private fun drawConsumables(cursor: PageCursor, data: TestPageData) {
        sectionTitle(cursor, "المستهلكات", "Consumables")

        if (data.consumables.isEmpty()) {
            honestEmpty(cursor, "لم تُبلّغ الطابعة عن بيانات مستهلكات (Not reported).")
        } else {
            val barWidth = cursor.usableWidth - 170f
            data.consumables.forEach { consumable ->
                cursor.ensureSpace(46f)
                val c = cursor.canvas
                val y = cursor.y
                c.drawText(consumable.nameAr, MARGIN, y + 18f, arabicPaint(10f, INK_DARK, bold = true))
                val level = consumable.levelPercent
                if (level != null) {
                    // REAL percentage only — bar fill equals the reported level.
                    val track = RectF(MARGIN + 130f, y + 6f, MARGIN + 130f + barWidth, y + 24f)
                    c.drawRoundRect(track, 9f, 9f, trackPaint())
                    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = when {
                            level == 0 -> Color.rgb(196, 60, 60)
                            level <= 15 -> Color.rgb(229, 166, 60)
                            else -> BRAND_BLUE
                        }
                    }
                    c.drawRoundRect(
                        RectF(
                            track.left, track.top,
                            track.left + track.width() * level / 100f, track.bottom
                        ),
                        9f, 9f, fillPaint
                    )
                    c.drawText("$level%", track.right + 12f, y + 20f, textPaint(10f, INK_DARK, bold = true))
                } else {
                    c.drawText(
                        "لم تُبلَّغ (${consumable.status})",
                        MARGIN + 130f, y + 20f, arabicPaint(10f, INK_MUTED)
                    )
                }
                cursor.y += 34f
            }
        }

        if (data.consumableComponents.isNotEmpty()) {
            cursor.ensureSpace(40f + data.consumableComponents.size * 30f)
            cursor.y += 8f
            cursor.canvas.drawText(
                "مكونات الجهاز المُبلَّغة", MARGIN, cursor.y, arabicPaint(10f, INK_MUTED, bold = true)
            )
            cursor.y += 14f
            drawRowGrid(cursor, data.consumableComponents, MARGIN, cursor.usableWidth, columns = 2)
        }
        divider(cursor)
    }

    // ---------------------------------------------------------------- trays

    private fun drawTrays(cursor: PageCursor, data: TestPageData) {
        sectionTitle(cursor, "الأدراج والورق", "Trays & paper")
        if (data.trays.isEmpty()) {
            honestEmpty(cursor, "لم تُبلّغ الطابعة عن بيانات أدراج (Not reported).")
        } else {
            data.trays.forEach { tray ->
                cursor.ensureSpace(34f)
                val c = cursor.canvas
                val y = cursor.y
                c.drawText(tray.name, MARGIN, y + 16f, textPaint(10f, INK_DARK, bold = true))
                val levelText = tray.paperLevelPercent?.let { "$it%" } ?: "Not reported"
                c.drawText(
                    "${tray.state} · paper: $levelText",
                    MARGIN + 220f, y + 16f, textPaint(10f, INK_MUTED)
                )
                cursor.y += 26f
            }
        }
        divider(cursor)
    }

    // ----------------------------------------------------------- diagnostics

    private fun drawDiagnostics(cursor: PageCursor, data: TestPageData) {
        sectionTitle(cursor, "التشخيص — نتائج مُتحقَّق منها", "Diagnostics — verified results")
        if (data.diagnostics.verifiedRows.isEmpty()) {
            honestEmpty(cursor, "لا توجد نتائج مُتحقَّق منها بعد (Not reported).")
        } else {
            drawRowGrid(cursor, data.diagnostics.verifiedRows, MARGIN, cursor.usableWidth, columns = 2)
        }

        if (data.diagnostics.unverifiedRows.isNotEmpty()) {
            // Clearly separated: unverified limitations never mix with results.
            val boxHeight = 56f + data.diagnostics.unverifiedRows.size * 58f
            cursor.ensureSpace(boxHeight + 16f)
            cursor.y += 12f
            val boxTop = cursor.y
            val box = RectF(MARGIN, boxTop, PAGE_WIDTH - MARGIN, boxTop + boxHeight)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFF6E5.toInt() }
            cursor.canvas.drawRoundRect(box, 12f, 12f, bg)
            cursor.canvas.drawRect(box, borderPaint(WARN_BORDER, dashed = true))
            cursor.y = boxTop + 26f
            cursor.canvas.drawText(
                "حدود غير مُتحقَّق منها (لا تُعد نتائج)",
                MARGIN + 18f, cursor.y, arabicPaint(10.5f, WARN_BORDER, bold = true)
            )
            cursor.canvas.drawText(
                "Unverified limitations — NOT verified results",
                MARGIN + 18f, cursor.y + 16f, textPaint(8f, INK_MUTED)
            )
            cursor.y += 34f
            data.diagnostics.unverifiedRows.forEach { row ->
                cursor.canvas.drawText(
                    "• ${row.labelAr}: ${row.valueAr}",
                    MARGIN + 18f, cursor.y + 14f, arabicPaint(9.5f, INK_DARK)
                )
                cursor.y += 56f
            }
            cursor.y = box.bottom + 16f
        }
        divider(cursor)
    }

    // ---------------------------------------------------------- job history

    /**
     * The app's own job log for this printer. Never mixed into diagnostics:
     * it is app-recorded history, and the section says so on its face.
     */
    private fun drawJobHistory(cursor: PageCursor, data: TestPageData) {
        sectionTitle(cursor, "سجل المهام", "Job history (app log)")
        cursor.ensureSpace(34f)
        cursor.canvas.drawText(
            "من سجل التطبيق على هذا الجهاز، لا من الطابعة · From the app's own log on this device, not the printer",
            MARGIN, cursor.y + 14f, arabicPaint(7.5f, INK_MUTED)
        )
        cursor.y += 26f
        when {
            !data.jobHistoryLoaded ->
                honestEmpty(cursor, "لم يُحمَّل سجل المهام لهذا التقرير (Not reported).")
            data.jobHistory.isEmpty() ->
                honestEmpty(cursor, "لا توجد مهام مسجلة لهذه الطابعة بعد (No jobs recorded).")
            else -> drawRowGrid(cursor, data.jobHistory, MARGIN, cursor.usableWidth, columns = 2)
        }
        divider(cursor)
    }

    // ------------------------------------------------------ visual elements

    private fun drawVisualElements(cursor: PageCursor, data: TestPageData) {
        sectionTitle(cursor, "عناصر فحص جودة الطباعة", "Print-quality test elements")
        val plan = data.visuals
        val w = cursor.usableWidth

        if (plan.cmykCalibration) {
            cursor.ensureSpace(120f)
            cursor.canvas.drawText("CMYK calibration blocks", MARGIN, cursor.y + 14f, textPaint(9f, INK_MUTED))
            cursor.y += 26f
            val blockW = (w - 3 * 14f) / 4f
            val solids = listOf(
                Color.rgb(0, 159, 227), // C
                Color.rgb(229, 0, 125), // M
                Color.rgb(255, 213, 0), // Y
                Color.rgb(20, 20, 20)   // K
            )
            solids.forEachIndexed { index, color ->
                val left = MARGIN + index * (blockW + 14f)
                cursor.canvas.drawRect(
                    RectF(left, cursor.y, left + blockW, cursor.y + 46f), solidPaint(color)
                )
                // 50% tint twin — exposes toner density and banding issues.
                cursor.canvas.drawRect(
                    RectF(left, cursor.y + 52f, left + blockW, cursor.y + 78f),
                    solidPaint(tint(color, 0.5f))
                )
            }
            cursor.y += 92f
        }

        if (plan.cmyGradients) {
            cursor.ensureSpace(130f)
            cursor.canvas.drawText("CMY gradients (0→100%)", MARGIN, cursor.y + 14f, textPaint(9f, INK_MUTED))
            cursor.y += 26f
            listOf(
                Color.rgb(0, 159, 227),
                Color.rgb(229, 0, 125),
                Color.rgb(255, 213, 0)
            ).forEachIndexed { index, color ->
                val top = cursor.y + index * 30f
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        MARGIN, top, PAGE_WIDTH - MARGIN, top,
                        color, Color.WHITE, Shader.TileMode.CLAMP
                    )
                }
                cursor.canvas.drawRect(
                    RectF(MARGIN, top, PAGE_WIDTH - MARGIN, top + 22f), paint
                )
            }
            cursor.y += 3 * 30f + 10f
        }

        if (plan.grayscaleRamp) {
            cursor.ensureSpace(96f)
            cursor.canvas.drawText("Grayscale ramp (11 steps)", MARGIN, cursor.y + 14f, textPaint(9f, INK_MUTED))
            cursor.y += 26f
            val stepW = w / 11f
            for (step in 0..10) {
                val level = step * 25 // 0..250 (never pure white — paper stays visible)
                val left = MARGIN + step * stepW
                cursor.canvas.drawRect(
                    RectF(left, cursor.y, left + stepW, cursor.y + 44f),
                    solidPaint(Color.rgb(255 - level, 255 - level, 255 - level))
                )
            }
            cursor.y += 58f
        }

        if (plan.textClarity) {
            cursor.ensureSpace(210f)
            cursor.canvas.drawText(
                "Text clarity — Arabic + Latin at 18/12/8/6 pt",
                MARGIN, cursor.y + 14f, textPaint(9f, INK_MUTED)
            )
            cursor.y += 30f
            listOf(18f, 12f, 8f, 6f).forEach { size ->
                cursor.ensureSpace(44f)
                cursor.canvas.drawText(
                    "الطابعة تعمل بشكل صحيح — TolbaPrint ${size.toInt()}pt",
                    MARGIN, cursor.y + pt(size), arabicPaint(size, INK_DARK)
                )
                cursor.y += pt(size) + 14f
            }
            cursor.y += 8f
        }

        if (plan.thinLineLadder) {
            cursor.ensureSpace(120f)
            cursor.canvas.drawText(
                "Thin-line ladder (0.1→1.0 mm)",
                MARGIN, cursor.y + 14f, textPaint(9f, INK_MUTED)
            )
            cursor.y += 26f
            for (step in 1..10) {
                val lineWidth = max(mm(step / 10f), 0.75f)
                cursor.canvas.drawRect(
                    RectF(MARGIN, cursor.y, PAGE_WIDTH - MARGIN, cursor.y + lineWidth),
                    solidPaint(Color.BLACK)
                )
                cursor.y += lineWidth + 8f
            }
            cursor.y += 6f
        }

        if (plan.geometryShapes) {
            cursor.ensureSpace(130f)
            cursor.canvas.drawText("Geometry shapes", MARGIN, cursor.y + 14f, textPaint(9f, INK_MUTED))
            cursor.y += 26f
            val size = 84f
            val stroke = borderPaint(INK_DARK)
            // Circle (roundness check)
            cursor.canvas.drawOval(
                RectF(MARGIN, cursor.y, MARGIN + size, cursor.y + size), stroke
            )
            // Square
            val sqLeft = MARGIN + size + 24f
            cursor.canvas.drawRect(
                RectF(sqLeft, cursor.y, sqLeft + size, cursor.y + size), stroke
            )
            // Filled triangle
            val triLeft = sqLeft + size + 24f
            val path = Path().apply {
                moveTo(triLeft, cursor.y + size)
                lineTo(triLeft + size / 2f, cursor.y)
                lineTo(triLeft + size, cursor.y + size)
                close()
            }
            cursor.canvas.drawPath(path, solidPaint(BRAND_BLUE))
            // Diagonal cross — head-alignment checker
            val crossLeft = triLeft + size + 24f
            cursor.canvas.drawLine(crossLeft, cursor.y, crossLeft + size, cursor.y + size, stroke)
            cursor.canvas.drawLine(crossLeft, cursor.y + size, crossLeft + size, cursor.y, stroke)
            cursor.y += size + 18f
        }

        if (plan.marginMarks) {
            cursor.ensureSpace(70f)
            cursor.canvas.drawText("Margin / alignment marks", MARGIN, cursor.y + 14f, textPaint(9f, INK_MUTED))
            cursor.y += 26f
            val stroke = borderPaint(INK_DARK)
            val len = 22f
            val left = MARGIN
            val right = PAGE_WIDTH - MARGIN
            listOf(
                Pair(left, cursor.y), Pair(right, cursor.y),
                Pair(left, cursor.y + 30f), Pair(right, cursor.y + 30f)
            ).forEach { (x, y) ->
                cursor.canvas.drawLine(x - len / 2, y, x + len / 2, y, stroke)
                cursor.canvas.drawLine(x, y - len / 2, x, y + len / 2, stroke)
            }
            // Center mark
            cursor.canvas.drawLine(
                PAGE_WIDTH / 2f - len, cursor.y + 15f, PAGE_WIDTH / 2f + len, cursor.y + 15f,
                solidPaint(BRAND_PURPLE)
            )
            cursor.y += 48f
        }

        if (plan.orientationArrows) {
            cursor.ensureSpace(120f)
            cursor.canvas.drawText(
                "Orientation arrows (paper top edge)",
                MARGIN, cursor.y + 14f, textPaint(9f, INK_MUTED)
            )
            cursor.y += 26f
            drawArrow(cursor.canvas, MARGIN + 30f, cursor.y + 90f, MARGIN + 30f, cursor.y + 30f, BRAND_BLUE)
            drawArrow(cursor.canvas, MARGIN + 110f, cursor.y + 30f, MARGIN + 170f, cursor.y + 30f, BRAND_PURPLE)
            cursor.canvas.drawText("TOP", MARGIN + 20f, cursor.y + 110f, textPaint(9f, INK_MUTED, bold = true))
            cursor.y += 118f
        }
    }

    private fun drawArrow(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = 4f
        }
        c.drawLine(x0, y0, x1, y1, paint)
        val angle = Math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())
        val head = 14f
        for (spread in listOf(2.6, -2.6)) {
            c.drawLine(
                x1, y1,
                (x1 - head * Math.cos(angle + spread)).toFloat(),
                (y1 - head * Math.sin(angle + spread)).toFloat(),
                paint
            )
        }
    }

    // -------------------------------------------------------------- shared

    private fun sectionTitle(cursor: PageCursor, titleAr: String, titleEn: String) {
        cursor.ensureSpace(64f)
        val c = cursor.canvas
        c.drawRect(
            RectF(MARGIN, cursor.y + 2f, MARGIN + 8f, cursor.y + 30f), solidPaint(BRAND_BLUE)
        )
        c.drawRect(
            RectF(MARGIN + 10f, cursor.y + 2f, MARGIN + 14f, cursor.y + 30f), solidPaint(BRAND_PURPLE)
        )
        c.drawText(titleAr, MARGIN + 24f, cursor.y + 22f, arabicPaint(13f, INK_DARK, bold = true))
        c.drawText(
            titleEn, PAGE_WIDTH - MARGIN, cursor.y + 22f,
            textPaint(9f, INK_MUTED, alignRight = true)
        )
        cursor.y += 44f
    }

    private fun honestEmpty(cursor: PageCursor, messageAr: String) {
        cursor.ensureSpace(40f)
        cursor.canvas.drawText(messageAr, MARGIN, cursor.y + 18f, arabicPaint(10f, INK_MUTED))
        cursor.y += 30f
    }

    private fun divider(cursor: PageCursor) {
        cursor.ensureSpace(20f)
        cursor.canvas.drawLine(
            MARGIN, cursor.y, PAGE_WIDTH - MARGIN, cursor.y, borderPaint(HAIRLINE)
        )
        cursor.y += 22f
    }

    private fun solidPaint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun trackPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEDF2F9.toInt() }

    private fun borderPaint(color: Int, dashed: Boolean = false): Paint {
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = if (dashed) 2f else 1.5f
            if (dashed) pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
        }
    }

    private fun textPaint(sizePt: Float, color: Int, bold: Boolean = false, alignRight: Boolean = false): Paint {
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = pt(sizePt)
            typeface = if (bold) Typeface.create(pdfTypeface, Typeface.BOLD) else pdfTypeface
            if (alignRight) textAlign = Paint.Align.RIGHT
        }
    }

    private fun titlePaint(sizePt: Float, color: Int): Paint {
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = pt(sizePt)
            typeface = Typeface.create(pdfTypeface, Typeface.BOLD)
        }
    }

    /** Arabic runs use the bundled Cairo face; platform layout still shapes the text. */
    private fun arabicPaint(
        sizePt: Float,
        color: Int,
        bold: Boolean = false,
        alignRight: Boolean = false
    ): Paint {
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = pt(sizePt)
            typeface = if (bold) Typeface.create(pdfTypeface, Typeface.BOLD) else pdfTypeface
            if (alignRight) textAlign = Paint.Align.RIGHT
        }
    }

    private fun tint(color: Int, fraction: Float): Int {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return Color.rgb(
            (r + (255 - r) * fraction).toInt(),
            (g + (255 - g) * fraction).toInt(),
            (b + (255 - b) * fraction).toInt()
        )
    }

    private fun formatStamp(ms: Long): String {
        val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return format.format(java.util.Date(ms))
    }

    private fun loadLogo(context: Context): Bitmap? {
        return runCatching {
            context.assets.open("branding/tolbaprint_logo.png").use { input ->
                BitmapFactory.decodeStream(input)
            }
        }.getOrNull()
    }

    private fun loadPrinterImage(image: TestPageImageData): Bitmap? {
        val path = image.localPath ?: return null
        if (path.isBlank()) return null
        return runCatching { BitmapFactory.decodeFile(path) }
            .getOrNull()?.takeIf { it.width > 0 && it.height > 0 }
    }
}
