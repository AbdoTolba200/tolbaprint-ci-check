package com.mtolba.printerhubpro.document

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
 * Row 8.37.m: a deck's pictures reach the page.
 *
 * Before this, the renderer counted the picture shapes and said so in one line - "N picture(s) not drawn: media parts
 * are not resolved yet" - while the geometry model already knew each picture's box and relationship id and the media
 * reader already had the bytes. The two were never joined, so a deck printed its text and shapes and lost its pictures.
 *
 * What this pins, and the mutation that must red:
 *  - the picture is drawn INSIDE the box the slide gives it: the pixel at the centre of that box is the picture's own
 *    colour. Drawing the marked box instead, or drawing nothing, reds it.
 *  - it is not stretched over the page: a pixel just above the box is still the white page. Scaling the picture to the
 *    slide, or placing it at the origin, reds it.
 *  - a slide whose pictures were all drawn loses nothing: the page is not marked and carries no gap line. Keeping the
 *    old blanket sentence reds it.
 *  - a picture whose media part the deck no longer carries keeps the marked box and gets its own reason, not the old
 *    one: the deck, not the renderer, is what is missing.
 *
 * Robolectric in NATIVE graphics mode, so this is a real Canvas over a real Bitmap and the assertions read pixels.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row8_37mSlidePicturesDrawnTest {

    private val pictureColor = Color.rgb(0x2E, 0x86, 0x4A)

    @Before
    fun pointTheOutputSomewhereWritable() {
        System.setProperty(SlideRenderer.OUT_DIR_PROPERTY, File("build/slide-render-837m").absolutePath)
    }

    /** A real PNG, made here rather than shipped: a solid square of [pictureColor]. */
    private fun picturePng(): ByteArray {
        val bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        for (y in 0 until 40) for (x in 0 until 40) bitmap.setPixel(x, y, pictureColor)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun zip(vararg parts: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, content) in parts) {
                z.putNextEntry(ZipEntry(name))
                z.write(content)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun text(value: String): ByteArray = value.toByteArray()

    /**
     * One slide, one picture. The picture's box is off 914400x1828800 EMU, 1828800 square: at the renderer's 2x scale
     * that is a 288 px box whose top-left is (144, 288), so its centre is (288, 432).
     */
    private fun deck(withMedia: Boolean): ByteArray {
        val parts = ArrayList<Pair<String, ByteArray>>()
        parts += "ppt/presentation.xml" to text(
            """<p:presentation><p:sldSz cx="12192000" cy="6858000"/><p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst></p:presentation>"""
        )
        parts += "ppt/_rels/presentation.xml.rels" to text(
            """<Relationships><Relationship Id="rId1" Type="x" Target="slides/slide1.xml"/></Relationships>"""
        )
        parts += "ppt/slides/slide1.xml" to text(
            """<p:sld xmlns:p="x" xmlns:a="y" xmlns:r="z"><p:cSld><p:spTree>
                <p:pic><p:nvPicPr><p:cNvPr id="5" name="Picture 5"/></p:nvPicPr>
                  <p:blipFill><a:blip r:embed="rId3"/></p:blipFill>
                  <p:spPr><a:xfrm><a:off x="914400" y="1828800"/><a:ext cx="1828800" cy="1828800"/></a:xfrm></p:spPr></p:pic>
                </p:spTree></p:cSld></p:sld>"""
        )
        parts += "ppt/slides/_rels/slide1.xml.rels" to text(
            """<Relationships><Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/image1.png"/></Relationships>"""
        )
        if (withMedia) parts += "ppt/media/image1.png" to picturePng()
        return zip(*parts.toTypedArray())
    }

    private fun renderPage(deck: ByteArray): SlideRenderer.RenderedSlide = SlideRenderer.renderSlide(
        (PptxSlideGeometryParser.parse(deck) as SlideGeometry.Deck).slides.single(),
        pictures = SlidePictures.bySlide(deck)[1].orEmpty(),
    )

    @Test
    fun thePictureIsDrawnInsideItsOwnBox() {
        val rendered = renderPage(deck(withMedia = true))
        val bitmap = rendered.bitmap
        assertEquals("the picture's own colour is not in its box", pictureColor, bitmap.getPixel(288, 432))
        // Not stretched over the page: the band above the box is still the white page.
        assertEquals("the picture was drawn outside its box", Color.WHITE, bitmap.getPixel(288, 200))
        // And the box is not marked as missing any more.
        assertEquals("a drawn picture still produced a gap line: ${rendered.gaps}", 0, rendered.gaps.size)
        assertFalse(rendered.gaps.toString(), rendered.gaps.any { it.contains("picture(s) not drawn") })
    }

    @Test
    fun aSlideWhosePicturesWereAllDrawnIsNotMarked() {
        val result = SlideRenderer.render(deck(withMedia = true))
        assertTrue(result.code, result.ok)
        val page = result.pages.single()
        assertFalse("the page is marked even though nothing was lost", page.approximate)
        assertTrue(page.unmodelled.toString(), page.unmodelled.isEmpty())
    }

    @Test
    fun aPictureTheDeckNoLongerCarriesSaysSoAndKeepsItsBox() {
        val rendered = renderPage(deck(withMedia = false))
        assertNotEquals("a missing media part was drawn as if it were there", pictureColor, rendered.bitmap.getPixel(288, 432))
        assertTrue(
            "the reason does not name the deck as the thing that is missing: ${rendered.gaps}",
            rendered.gaps.any { it.contains("no longer carries their media parts") },
        )
        assertFalse(
            "the old blanket sentence survived: ${rendered.gaps}",
            rendered.gaps.any { it.contains("media parts are not resolved yet") },
        )
    }

    @Test
    fun theJoinIsByRelationshipIdNotByOrder() {
        val deck = deck(withMedia = true)
        val pictures = SlidePictures.bySlide(deck)
        assertEquals(setOf("rId3"), pictures.getValue(1).keys)
        assertTrue("the bytes did not reach the join", pictures.getValue(1).getValue("rId3") != null)
    }
}
