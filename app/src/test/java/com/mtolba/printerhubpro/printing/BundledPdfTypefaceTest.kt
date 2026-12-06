package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Packaging and caller guards. Pixel checks of generated PDFs are separate. */
class BundledPdfTypefaceTest {
    private fun root(): File = if (File("src/main").isDirectory) File(".") else File("app")
    private fun source(path: String) = File(root(), "src/main/java/com/mtolba/printerhubpro/$path").readText()

    @Test fun cairoIsBundledWithItsLicenseAndArabicCmap() {
        val font = File(root(), "src/main/assets/fonts/Cairo-Regular.ttf")
        val bytes = font.readBytes()
        assertTrue("font is not a placeholder", bytes.size > 100_000)
        assertEquals(listOf<Byte>(0, 1, 0, 0), bytes.take(4))
        assertTrue(String(bytes, Charsets.ISO_8859_1).contains("cmap"))
        assertTrue(File(root(), "src/main/assets/fonts/Cairo-OFL.txt").readText().contains("SIL OPEN FONT LICENSE"))
    }

    @Test fun articleCallerSuppliesBundledFaceAndBothPaintsUseIt() {
        val host = source("FlutterFrontendActivity.kt")
            .substringAfter("ArticlePdfRenderer.render(").substringBefore("mapOf(")
        assertTrue(host.contains("BundledPdfTypeface.load(applicationContext)"))
        val renderer = source("printing/ArticlePdfRenderer.kt")
        assertTrue(renderer.contains("pdfTypeface: Typeface"))
        assertTrue(renderer.contains("Typeface.create(pdfTypeface, Typeface.BOLD)"))
        assertTrue(renderer.contains("this.typeface = pdfTypeface"))
        assertFalse(renderer.contains("Typeface.DEFAULT"))
    }

    @Test fun testPageOwnsItsBundledFaceAndUsesItForEveryTextPaint() {
        val renderer = source("testpage/TestPagePdfRenderer.kt")
        assertTrue(renderer.contains("BundledPdfTypeface.load(context)"))
        assertTrue(renderer.contains("private val pdfTypeface: Typeface"))
        assertTrue(renderer.contains("Typeface.create(pdfTypeface, Typeface.BOLD)"))
        assertFalse(renderer.contains("Typeface.DEFAULT"))
        assertFalse(renderer.contains("Typeface.SANS_SERIF"))
        val loader = source("printing/BundledPdfTypeface.kt")
        assertTrue(loader.contains("Typeface.createFromAsset(context.assets, ASSET_PATH)"))
        assertTrue(loader.contains("fonts/Cairo-Regular.ttf"))
    }
}
