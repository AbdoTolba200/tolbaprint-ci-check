package com.mtolba.printerhubpro.document

import android.graphics.Bitmap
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

    private val MARK = Color.rgb(176, 96, 0)

    /** The tab's own fill colour. A band is counted rather than a single pixel read: the label is white glyphs inside
     *  a solid rect, so one point proves nothing about the tab it may or may not sit in. */
    private fun markPixels(bitmap: Bitmap, left: Int, top: Int, right: Int, bottom: Int): Int {
        var found = 0
        for (y in top until bottom) {
            for (x in left until right) if (bitmap.getPixel(x, y) == MARK) found++
        }
        return found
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
        // The names are tabs outside the boxes, never over text. The picture box has nothing above it, so its name is
        // the 28 px band above its top edge (260..288 px at 2x).
        assertTrue(
            "the picture's name is not on a tab above it",
            markPixels(bitmap, 144, 260, 240, 287) > 0,
        )
        // The group box has the picture box directly above it, so its band above is taken and its name goes in the band
        // below it (720..748 px). The two bands it must not use are asserted empty as well, so "below" is a choice and
        // not a coincidence of where the label happened to land.
        assertTrue("the group's name is not on a tab below it", markPixels(bitmap, 144, 721, 240, 747) > 0)
        assertEquals(
            "the group's name was drawn in the band above it, inside the picture",
            0,
            markPixels(bitmap, 144, 549, 240, 575),
        )
        assertEquals(
            "the group's name was drawn inside its own box, over its text",
            0,
            markPixels(bitmap, 144, 580, 240, 604),
        )
    }

    @Test
    fun aNameGoesInsideItsOwnBoxWhenBothOuterBandsAreTaken() {
        val result = SlideRenderer.render(stackedDeck("picture", "picture", "picture"))
        assertTrue(result.code, result.ok)
        val bitmap = BitmapFactory.decodeFile(result.pages[0].file.absolutePath)
        // Three pictures stacked with no gap. The middle one has a neighbour above and below, so both outer bands are
        // taken and its name goes in its own top band, which carries no text because a picture has none.
        assertTrue(
            "the middle picture's name is not in its own top band",
            markPixels(bitmap, 200, 401, 300, 427) > 0,
        )
        assertEquals("the band above it was used anyway", 0, markPixels(bitmap, 200, 373, 300, 399))
        assertEquals("the band below it was used anyway", 0, markPixels(bitmap, 200, 601, 300, 627))
    }

    @Test
    fun aNameIsLeftOutRatherThanDrawnOverTheBoxsOwnText() {
        val result = SlideRenderer.render(stackedDeck("picture", "group", "picture"))
        assertTrue(result.code, result.ok)
        val bitmap = BitmapFactory.decodeFile(result.pages[0].file.absolutePath)
        // The group's text starts about 16 px below its top edge, so its own top band is not empty either. With both
        // outer bands taken there is nowhere to put the name that is not over something, so there is no name: the
        // gap is deliberate and asserted here rather than drawn.
        assertEquals("a name was drawn in the band above the box", 0, markPixels(bitmap, 200, 373, 300, 399))
        assertEquals("a name was drawn in the box's own top band", 0, markPixels(bitmap, 200, 401, 300, 427))
        assertEquals("a name was drawn in the band below the box", 0, markPixels(bitmap, 200, 601, 300, 627))
        // The text itself is still drawn: leaving the name out must not leave the page blank. One line of 18 pt at 1.25
        // is 45 px at 2x, so the baseline is 36 px below the box's top edge and the glyphs sit just above it.
        var glyphPixels = 0
        for (y in 408 until 436) {
            for (x in 208 until 590) if (bitmap.getPixel(x, y) != Color.WHITE) glyphPixels++
        }
        assertTrue("the group's own text is not on the page", glyphPixels > 0)
    }

    /** One slide, three boxes stacked with no gap: the middle one has a neighbour above it and one below it. */
    private fun stackedDeck(first: String, middle: String, last: String): ByteArray = zip(
        "ppt/presentation.xml" to
            """<p:presentation><p:sldSz cx="12192000" cy="6858000"/><p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst></p:presentation>""",
        "ppt/_rels/presentation.xml.rels" to
            """<Relationships><Relationship Id="rId1" Type="x" Target="slides/slide1.xml"/></Relationships>""",
        "ppt/slides/slide1.xml" to """<p:sld xmlns:p="x" xmlns:a="y"><p:cSld><p:spTree>
            ${stackedShape(first, 100)}
            ${stackedShape(middle, 200)}
            ${stackedShape(last, 300)}
        </p:spTree></p:cSld></p:sld>""",
    )

    /** A 200x100 pt box at x=100 pt, [topPt] down the page, as the kind of shape the renderer cannot draw. */
    private fun stackedShape(kind: String, topPt: Int): String {
        val emu = 12700
        val xfrm = """<a:xfrm><a:off x="${100 * emu}" y="${topPt * emu}"/><a:ext cx="${200 * emu}" cy="${100 * emu}"/></a:xfrm>"""
        return when (kind) {
            "picture" -> """<p:pic><p:nvPicPr><p:cNvPr id="5" name="Picture 5"/></p:nvPicPr>
                <p:blipFill><a:blip r:embed="rId3"/></p:blipFill><p:spPr>$xfrm</p:spPr></p:pic>"""
            else -> """<p:grpSp><p:nvGrpSpPr><p:cNvPr id="4" name="Group 4"/></p:nvGrpSpPr>
                <p:grpSpPr>$xfrm</p:grpSpPr>
                <p:sp><p:txBody><a:p><a:r><a:t>Grouped text</a:t></a:r></a:p></p:txBody></p:sp></p:grpSp>"""
        }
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
