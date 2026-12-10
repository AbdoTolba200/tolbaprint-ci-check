package com.mtolba.printerhubpro.document

import android.graphics.BitmapFactory
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Row 8.55, patch 1b: the renderer actually draws, and the proof is a picture.
 *
 * Native graphics in Robolectric, so this is a real Canvas over a real Bitmap rather than a mock that accepts every
 * call and paints nothing. The PNGs land in [SlideRenderer.OUT_DIR_PROPERTY] so the CI step can upload them and a
 * person can look at the page instead of trusting a green test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row8_55SlideRenderTest {

    @Before
    fun pointTheOutputSomewhereWritable() {
        System.setProperty(
            SlideRenderer.OUT_DIR_PROPERTY,
            File("build/slide-render").absolutePath,
        )
    }

    private fun zip(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, c) in parts) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    /** Slide 1 is fully understood; slide 2 carries a group and a picture, so it cannot be exact. */
    private fun deck(): ByteArray = zip(
        "ppt/presentation.xml" to
            """<p:presentation><p:sldSz cx="12192000" cy="6858000"/><p:sldIdLst><p:sldId id="256" r:id="rId1"/><p:sldId id="257" r:id="rId2"/></p:sldIdLst></p:presentation>""",
        "ppt/_rels/presentation.xml.rels" to
            """<Relationships><Relationship Id="rId1" Type="x" Target="slides/slide1.xml"/><Relationship Id="rId2" Type="x" Target="slides/slide2.xml"/></Relationships>""",
        "ppt/slides/slide1.xml" to """<p:sld xmlns:p="x" xmlns:a="y"><p:cSld><p:spTree>
            <p:sp><p:nvSpPr><p:cNvPr id="2" name="Title 1"/></p:nvSpPr>
              <p:spPr><a:xfrm><a:off x="914400" y="457200"/><a:ext cx="4572000" cy="914400"/></a:xfrm>
                <a:solidFill><a:srgbClr val="1F4E79"/></a:solidFill></p:spPr>
              <p:txBody><a:p><a:pPr algn="ctr"/><a:r><a:rPr sz="2400"><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill></a:rPr><a:t>Quarterly numbers</a:t></a:r></a:p></p:txBody>
            </p:sp></p:spTree></p:cSld></p:sld>""",
        "ppt/slides/slide2.xml" to """<p:sld xmlns:p="x" xmlns:a="y" xmlns:r="z"><p:cSld><p:spTree>
            <p:grpSp><p:nvGrpSpPr><p:cNvPr id="4" name="Group 4"/></p:nvGrpSpPr>
              <p:grpSpPr><a:xfrm><a:off x="914400" y="3657600"/><a:ext cx="4572000" cy="914400"/></a:xfrm></p:grpSpPr>
              <p:sp><p:txBody><a:p><a:r><a:t>Grouped text</a:t></a:r></a:p></p:txBody></p:sp></p:grpSp>
            <p:pic><p:nvPicPr><p:cNvPr id="5" name="Picture 5"/></p:nvPicPr>
              <p:blipFill><a:blip r:embed="rId3"/></p:blipFill>
              <p:spPr><a:xfrm><a:off x="914400" y="1828800"/><a:ext cx="1828800" cy="1828800"/></a:xfrm></p:spPr></p:pic>
            </p:spTree></p:cSld></p:sld>""",
    )

    @Test
    fun onePngPerSlideAtTheSlideAspect() {
        val result = SlideRenderer.render(deck())
        assertTrue(result.code, result.ok)
        assertEquals(2, result.pages.size)
        assertEquals(listOf("slide-01.png", "slide-02.png"), result.pages.map { it.file.name })
        for (page in result.pages) {
            assertTrue("missing ${page.file}", page.file.length() > 0)
            val bitmap = BitmapFactory.decodeFile(page.file.absolutePath)
            // 12192000 EMU is 960 pt; at 2x that is 1920 px. 6858000 EMU is 540 pt, so 1080 px.
            assertEquals(1920, bitmap.width)
            assertEquals(1080, bitmap.height)
        }
    }

    @Test
    fun theFillAndTheTextAreActuallyPainted() {
        val result = SlideRenderer.render(deck())
        val bitmap = BitmapFactory.decodeFile(result.pages[0].file.absolutePath)
        // The title box starts at 914400 EMU = 72 pt = 144 px at 2x, and is 360x72 pt, so this point is inside it.
        assertEquals(0xFF1F4E79.toInt(), bitmap.getPixel(400, 200))
        // And the text is really on the page: white glyph pixels inside the fill, on the line the baseline sits on.
        // 24 pt at 2x is 48 px tall, and the first baseline lands near y = 120.
        var glyphPixels = 0
        for (x in 144 until 864 step 2) {
            if (bitmap.getPixel(x, 110) != 0xFF1F4E79.toInt()) glyphPixels++
        }
        assertTrue("no glyph pixels inside the title box", glyphPixels > 0)
    }

    @Test
    fun aPageThatLostSomethingIsMarkedAndSaysWhatItLost() {
        val result = SlideRenderer.render(deck())
        val clean = result.pages[0]
        assertFalse(clean.approximate)
        assertTrue(clean.unmodelled.isEmpty())

        val lossy = result.pages[1]
        assertTrue(lossy.approximate)
        assertTrue(lossy.unmodelled.any { it.startsWith("Group 4: group shape") })
        assertTrue(lossy.unmodelled.any { it.contains("picture(s) not drawn") })

        // The mark is on the page, not only in the result: the bottom band is not white any more.
        val bitmap = BitmapFactory.decodeFile(lossy.file.absolutePath)
        assertTrue(bitmap.getPixel(4, bitmap.height - 4) != Color.WHITE)
        // The name of what is missing is a tab on the box's border, never inside the space the shape's own text
        // occupies. The group box starts at 288 pt, which is 576 px at 2x, and its tab is the 28 px band above that
        // edge, filled with the mark colour. Before this the name was drawn inside the box, over the text.
        assertEquals(
            "the group box's name is not on a tab above it",
            Color.rgb(176, 96, 0),
            bitmap.getPixel(150, 570),
        )
    }

    @Test
    fun aFileThatIsNotADeckWritesNothingAndSaysWhy() {
        val before = SlideRenderer.outputDir().listFiles()?.size ?: 0
        val result = SlideRenderer.render(byteArrayOf(1, 2, 3))
        assertFalse(result.ok)
        assertEquals("NOT_A_ZIP", result.code)
        assertEquals(before, SlideRenderer.outputDir().listFiles()?.size ?: 0)
    }
}
