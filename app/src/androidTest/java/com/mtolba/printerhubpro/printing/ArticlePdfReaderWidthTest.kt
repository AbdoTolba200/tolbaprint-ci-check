package com.mtolba.printerhubpro.printing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.network.ReaderLayout
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec 52.19b, fix-branch half: the reader's page width is the page width in the file.
 *
 * This file exists only where 19b is present. ArticleRenderRequest and render(request, dir, typeface)
 * are new in that patch, so this does not compile on a tree without it - which is the point: it is the
 * compile-time half of a pair. Its sibling, ArticlePdfDeviceArtifactTest, carries the same two
 * assertions through a reflective helper so that it compiles on both sides of the fix; that one is the
 * red-first evidence, this one is the green evidence. Neither replaces the other.
 */
@RunWith(AndroidJUnit4::class)
class ArticlePdfReaderWidthTest {

    @Test
    fun aNarrowReaderPageWidthIsThePageWidthInTheFile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val narrowMm = 150
        val narrow = render(context, ReaderLayout(marginMm = 15, fontPt = 11, pageWidthMm = narrowMm), "narrow")
        val wide = render(context, ReaderLayout(marginMm = 15, fontPt = 11, pageWidthMm = 210), "default")

        val narrowWidth = mediaBoxes(narrow.readBytes()).first().let { it[2] - it[0] }
        val wideWidth = mediaBoxes(wide.readBytes()).first().let { it[2] - it[0] }
        val expectedPt = narrowMm * 72f / 25.4f
        println(
            "WITNESS_WIDTH requestedMm=$narrowMm expectedPt=$expectedPt actualPt=$narrowWidth defaultPt=$wideWidth"
        )

        assertEquals(
            "a $narrowMm mm reader page must be $expectedPt pt wide in the file",
            expectedPt,
            narrowWidth,
            1f
        )
        assertTrue(
            "a 210 mm page must be wider than a $narrowMm mm page, saw $wideWidth and $narrowWidth",
            wideWidth > narrowWidth + 20f
        )
    }

    private fun render(context: Context, layout: ReaderLayout, name: String): File {
        val outDir = File(context.getExternalFilesDir(null), "pdf-witness").apply { mkdirs() }
        val request = ArticleRenderRequest(
            title = "Device witness",
            paragraphs = listOf(
                "This file was written by the app's own renderer on the device, for the byte witness.",
                "Synthetic text only, no article and nothing of the user's."
            ),
            layout = layout
        )
        val result = ArticlePdfRenderer.render(request, outDir, BundledPdfTypeface.load(context))
        val pullable = File(outDir, "article-$name.pdf")
        result.file.copyTo(pullable, overwrite = true)
        return pullable
    }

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
}
