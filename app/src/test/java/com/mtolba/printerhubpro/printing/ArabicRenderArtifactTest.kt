package com.mtolba.printerhubpro.printing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A pixel sample a person can look at, built from the same text paint and layout the article PDF uses.
 *
 * PdfDocument cannot be instantiated under Robolectric (startPage throws "document is closed", because the
 * platform document has no native handle there), so CI cannot produce the PDF itself without a device. What it
 * can produce is what a reviewer needs to judge: the bundled Cairo face shaping Arabic on a real native canvas.
 * The PDF container is covered by the caller guard in BundledPdfTypefaceTest and, later, by a real printer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArabicRenderArtifactTest {
    @Test fun arabicTextRendersWithTheBundledFaceIntoAViewablePng() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val out = File("build/outputs/arabic-render-review").apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(900, 420, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = TextPaint().apply {
            isAntiAlias = true
            textSize = 26f
            color = Color.BLACK
            typeface = BundledPdfTypeface.load(context)
        }
        var y = 30f
        for (line in listOf(
            "اختبار الطباعة العربية — Cairo",
            "هذا مستند عربي لاختبار اتصال الحروف واتجاه الكتابة.",
            "العربية والإنجليزية معاً: TolbaPrint 123، عدد النسخ ٢، A4.",
            "درج الورق فاضي أو الورق مش مركّب صح."
        )) {
            val layout = StaticLayout.Builder.obtain(line, 0, line.length, paint, 840)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .build()
            canvas.save()
            canvas.translate(30f, y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + 12f
        }
        val file = File(out, "arabic-render-sample.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        println("ARABIC_RENDER_REVIEW path=${file.absolutePath} bytes=${file.length()}")
        assertTrue("the sample must be written", file.length() > 2_000)
        val saved = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
        var inked = 0
        for (px in 0 until saved.width step 2) {
            for (py in 0 until saved.height step 2) {
                if (saved.getPixel(px, py) != Color.WHITE) inked++
            }
        }
        saved.recycle()
        assertTrue("the canvas must carry drawn glyphs, inked=$inked", inked > 500)
    }
}
