package com.mtolba.printerhubpro.printing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.testpage.TestPageDataBuilder
import com.mtolba.printerhubpro.testpage.TestPageImageData
import com.mtolba.printerhubpro.testpage.TestPagePdfRenderer
import com.mtolba.printerhubpro.testpage.TestPageVariant
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real native graphics output for human pixel inspection, not a shadow PDF. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArabicPdfArtifactTest {
    @Test fun bothRenderersWriteArabicPdfArtifacts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val out = File("build/outputs/arabic-pdf-review").apply { mkdirs() }
        val article = ArticlePdfRenderer.render(
            "اختبار الطباعة العربية",
            listOf("هذا مستند عربي لاختبار اتصال الحروف واتجاه الكتابة. الطابعة جاهزة لطباعة المستند.",
                "العربية والإنجليزية معاً: TolbaPrint 123. عدد النسخ ٢ ومقاس الورق A4."),
            out,
            BundledPdfTypeface.load(context)
        ).file
        article.copyTo(File(out, "article-arabic.pdf"), overwrite = true)
        val data = TestPageDataBuilder.build(
            variant = TestPageVariant.SHORT,
            printer = PrinterDevice(name = "طابعة المكتب العربية", ip = "192.0.2.1", modelHint = "Arabic PDF fixture"),
            image = TestPageImageData.NONE,
            appVersion = "PDF pixel review",
            generatedAtMs = 1_700_000_000_000L,
            jobHistory = emptyList()
        )
        val testPage = File(out, "test-page-arabic.pdf")
        TestPagePdfRenderer.render(context, data, testPage)
        for (name in listOf("article-arabic.pdf", "test-page-arabic.pdf")) {
            val pdf = File(out, name)
            println("ARABIC_PDF_REVIEW path=${pdf.absolutePath} bytes=${pdf.length()}")
            assertTrue("$name must contain a real PDF", pdf.length() > 1000)
            assertTrue(pdf.inputStream().use { String(it.readNBytes(5), Charsets.US_ASCII) } == "%PDF-")
        }
    }
}
