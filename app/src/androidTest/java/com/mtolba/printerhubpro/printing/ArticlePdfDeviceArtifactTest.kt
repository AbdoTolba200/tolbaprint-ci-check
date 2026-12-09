package com.mtolba.printerhubpro.printing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.network.ReaderLayout
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec 52.19 / 52.19b: the article PDF is a file this device wrote, and the reader's page width is in it.
 *
 * Read this before treating the row as witnessed. No renderer instrumented test existed before this file:
 * the only two renderer tests are JVM tests - ArabicRenderArtifactTest, which cannot instantiate PdfDocument
 * under Robolectric at all, and BundledPdfTypefaceTest, which asserts over source text. So this is a new
 * witness that was written, not an existing witness that now runs.
 *
 * The order of the assertions is deliberate. Structure is asserted. Text extraction is only printed:
 * PDFBox reading text out of a Skia-written PDF (subset font plus a ToUnicode CMap) has not been seen to
 * work yet, and an assertion written before that is seen would be an assertion about the extractor rather
 * than about the file.
 *
 * The input strings are synthetic on purpose. This runs on a public mirror and the PDF is uploaded as an
 * artifact, so nothing here may carry the user's own text.
 */
@RunWith(AndroidJUnit4::class)
class ArticlePdfDeviceArtifactTest {

    /** The reader's default page width, in millimetres, is 210; a narrower request is what 52.19b is about. */
    private val narrowRequest = ReaderLayout(marginMm = 15, fontPt = 11, pageWidthMm = 150)

    @Test
    fun articlePdfIsAFileThisDeviceWroteWithOneMediaBoxPerPage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val result = renderArticle(context, ReaderLayout())
        val bytes = result.file.readBytes()
        val boxes = mediaBoxes(bytes)
        val pageObjects = pageObjectCount(bytes)
        println(
            "WITNESS_PDF path=${result.file.absolutePath} bytes=${bytes.size} sha256=${sha256(bytes)} " +
                "rendererPages=${result.pages} pageObjects=$pageObjects mediaBoxes=${boxes.size} " +
                "mediaBox=${boxes.joinToString(";") { box -> box.joinToString(",") }}"
        )

        assertTrue(
            "the file must start with a PDF header, saw ${bytes.size} bytes",
            bytes.size > 8 && String(bytes, 0, 5, Charsets.ISO_8859_1) == "%PDF-"
        )
        assertEquals("the renderer's page count must be the number of page objects in the file", result.pages, pageObjects)
        assertEquals(
            "every page must carry its own MediaBox, saw $boxes",
            result.pages,
            boxes.size
        )
        for ((index, box) in boxes.withIndex()) {
            val width = box[2] - box[0]
            val height = box[3] - box[1]
            assertTrue("page $index has no width", width > 0f)
            assertTrue("page $index has no height", height > 0f)
            assertEquals("page $index must keep A4 proportions", 210f / 297f, width / height, 0.002f)
        }

        printTextExtraction(context, bytes)
    }

    /**
     * Red at this head, and it must stay red until the renderer takes the layout.
     *
     * At this head ArticlePdfRenderer.render accepts (title, paragraphs, outputDir, pdfTypeface) and nothing
     * else, so ReaderLayout.pageWidthMm reaches the page estimate and never reaches the file: every article is
     * written 595 pt wide, which is A4 at 210 mm, whatever width the reader asked for. The case therefore has to
     * survive a signature change, which is why it reaches the renderer through [renderArticle] rather than
     * through a compile-time call: it has to compile on both sides of the fix to be able to fail on one and pass
     * on the other.
     */
    @Test
    fun theReaderPageWidthReachesTheFile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val seam = pageWidthSeam()
            ?: throw AssertionError(
                "ArticlePdfRenderer.render accepts (title, paragraphs, outputDir, pdfTypeface) only, so " +
                    "ReaderLayout.pageWidthMm cannot reach the PDF: every article is written 595 pt wide whatever " +
                    "the reader asks for. The fix is expected to add either render(..., layout: ReaderLayout) or " +
                    "render(..., pageWidthMm: Int); neither exists at this head."
            )

        val narrow = renderArticle(context, narrowRequest)
        val narrowWidth = mediaBoxes(narrow.file.readBytes()).first().let { it[2] - it[0] }
        val expectedPt = narrowRequest.pageWidthMm * 72f / 25.4f
        val wide = renderArticle(context, ReaderLayout(pageWidthMm = 210))
        val wideWidth = mediaBoxes(wide.file.readBytes()).first().let { it[2] - it[0] }
        println(
            "WITNESS_WIDTH seam=${seam.name} requestedMm=${narrowRequest.pageWidthMm} expectedPt=$expectedPt " +
                "actualPt=$narrowWidth defaultRequestPt=$wideWidth"
        )

        assertEquals(
            "the page must be as wide as the reader asked: ${narrowRequest.pageWidthMm} mm is $expectedPt pt",
            expectedPt,
            narrowWidth,
            1f
        )
        assertTrue(
            "a wider reader setting must produce a wider page, saw $wideWidth for 210 mm and $narrowWidth for 150 mm",
            wideWidth > narrowWidth + 20f
        )
    }

    /**
     * The renderer's signature is being changed by this row, so the file reaches it through one place.
     * At this head render() takes four arguments and no page width. The fix adds a fifth: either the reader
     * layout or the page width in millimetres. This is the only code to touch when that lands.
     */
    private fun renderArticle(context: Context, layout: ReaderLayout): ArticlePdfRenderer.Result {
        val outDir = File(context.getExternalFilesDir(null), WITNESS_DIR).apply { mkdirs() }
        val typeface = BundledPdfTypeface.load(context)
        val rendererClass = ArticlePdfRenderer::class.java
        val instance = rendererClass.getField("INSTANCE").get(null)
        val rendered = when (val seam = pageWidthSeam()) {
            null -> rendererClass.methods
                .first { it.name == "render" && it.parameterTypes.size == 4 }
                .invoke(instance, WITNESS_TITLE, WITNESS_PARAGRAPHS, outDir, typeface) as ArticlePdfRenderer.Result
            else -> {
                val fifth = seam.parameterTypes[4]
                val argument: Any = when {
                    fifth == ReaderLayout::class.java -> layout
                    fifth == Int::class.javaPrimitiveType || fifth == java.lang.Integer::class.java -> layout.pageWidthMm
                    else -> throw AssertionError(
                        "render()'s fifth parameter is ${fifth.name}; the seam is expected to be ReaderLayout " +
                            "or Int (page width in mm)"
                    )
                }
                seam.invoke(instance, WITNESS_TITLE, WITNESS_PARAGRAPHS, outDir, typeface, argument)
                    as ArticlePdfRenderer.Result
            }
        }
        // The renderer names its output with a random UUID. Copy it to the one path the workflow pulls.
        val pullable = File(outDir, WITNESS_FILE)
        rendered.file.copyTo(pullable, overwrite = true)
        return ArticlePdfRenderer.Result(pullable, rendered.pages)
    }

    private fun pageWidthSeam(): java.lang.reflect.Method? =
        ArticlePdfRenderer::class.java.methods
            .firstOrNull { it.name == "render" && it.parameterTypes.size == 5 }

    /** Every /MediaBox in the file, in file order, as [llx, lly, urx, ury]. */
    private fun mediaBoxes(bytes: ByteArray): List<FloatArray> {
        val text = String(bytes, Charsets.ISO_8859_1)
        val found = ArrayList<FloatArray>()
        var at = text.indexOf("/MediaBox")
        while (at >= 0) {
            val open = text.indexOf('[', at)
            val close = if (open >= 0) text.indexOf(']', open) else -1
            if (open in 0 until close) {
                val numbers = text.substring(open + 1, close)
                    .trim()
                    .split(Regex("\\s+"))
                    .mapNotNull { it.toFloatOrNull() }
                if (numbers.size == 4) found.add(numbers.toFloatArray())
            }
            at = text.indexOf("/MediaBox", at + 1)
        }
        return found
    }

    private fun pageObjectCount(bytes: ByteArray): Int =
        Regex("/Type\\s*/Page(?![s\\w])").findAll(String(bytes, Charsets.ISO_8859_1)).count()

    /**
     * Printed, never asserted. What comes back here decides whether a text assertion can exist at all,
     * so the first run reports it and the assertion is written against what this device actually produced.
     */
    private fun printTextExtraction(context: Context, bytes: ByteArray) {
        runCatching {
            PDFBoxResourceLoader.init(context)
            PDDocument.load(bytes).use { document -> PDFTextStripper().getText(document) }
        }.onSuccess { text ->
            println(
                "WITNESS_TEXT_EXTRACT ok length=${text.length} " +
                    "text=${text.replace("\n", "\\n").take(600)}"
            )
        }.onFailure { failure ->
            println("WITNESS_TEXT_EXTRACT failed ${failure.javaClass.name}: ${failure.message}")
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val WITNESS_DIR = "pdf-witness"
        const val WITNESS_FILE = "article.pdf"
        const val WITNESS_TITLE = "Device witness"
        val WITNESS_PARAGRAPHS = listOf(
            "This file was written by the app's own renderer on the device, for the byte witness.",
            "Synthetic text only, no article and nothing of the user's.",
            "سطر عربي قصير للتحقق من الاتصال"
        )
    }
}
