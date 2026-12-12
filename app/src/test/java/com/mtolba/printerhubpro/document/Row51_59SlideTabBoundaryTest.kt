package com.mtolba.printerhubpro.document

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.junit.Assert.assertEquals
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
 * Row 51.59: a group's label stays inside its own boundary.
 *
 * The renderer marks what it could not draw with a tab on the box. The defect was in where the tab could go: the
 * "is this band free" check counted only the other *named* boxes, so the band above a named box was called free
 * when a text box sat flush there - and that band is the text box. The name was then drawn over text that is not
 * its group's, which tells a reader nothing and hides what it covers.
 *
 * The fixture is the case the row names, built to be the defect rather than to look like one: three boxes flush
 * top to bottom - text, a picture (the only named one), text - so the only free space around the picture is its
 * own top band. A tab anywhere else is a red assertion below, not a picture someone has to squint at.
 *
 * Native graphics, so this is a real Canvas over a real Bitmap. Same harness as Row8_55SlideRenderTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row51_59SlideTabBoundaryTest {

    @Before
    fun pointTheOutputSomewhereWritable() {
        System.setProperty(
            SlideRenderer.OUT_DIR_PROPERTY,
            File("build/slide-render").absolutePath,
        )
    }

    private val MARK = Color.rgb(176, 96, 0)

    /** The tab's own fill colour. A band is counted rather than a single pixel read: the label is white glyphs
     *  inside a solid rect, so one point proves nothing about the tab it may or may not sit in. */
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

    /**
     * One slide, three boxes sharing the same left edge and width, each starting where the one above ends:
     * a text box, then a picture (the named box), then another text box.
     */
    private fun deck(): ByteArray = zip(
        "ppt/presentation.xml" to
            """<p:presentation><p:sldSz cx="12192000" cy="6858000"/><p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst></p:presentation>""",
        "ppt/_rels/presentation.xml.rels" to
            """<Relationships><Relationship Id="rId1" Type="x" Target="slides/slide1.xml"/></Relationships>""",
        "ppt/slides/slide1.xml" to """<p:sld xmlns:p="x" xmlns:a="y" xmlns:r="z"><p:cSld><p:spTree>
            <p:sp><p:nvSpPr><p:cNvPr id="2" name="Text 2"/></p:nvSpPr>
              <p:spPr><a:xfrm><a:off x="914400" y="1000000"/><a:ext cx="1828800" cy="500000"/></a:xfrm></p:spPr>
              <p:txBody><a:p><a:r><a:t>Text that is not the picture's</a:t></a:r></a:p></p:txBody>
            </p:sp>
            <p:pic><p:nvPicPr><p:cNvPr id="5" name="Picture 5"/></p:nvPicPr>
              <p:blipFill><a:blip r:embed="rId3"/></p:blipFill>
              <p:spPr><a:xfrm><a:off x="914400" y="1500000"/><a:ext cx="1828800" cy="1000000"/></a:xfrm></p:spPr></p:pic>
            <p:sp><p:nvSpPr><p:cNvPr id="3" name="Text 3"/></p:nvSpPr>
              <p:spPr><a:xfrm><a:off x="914400" y="2500000"/><a:ext cx="1828800" cy="500000"/></a:xfrm></p:spPr>
              <p:txBody><a:p><a:r><a:t>Text below it</a:t></a:r></a:p></p:txBody>
            </p:sp>
            </p:spTree></p:cSld></p:sld>""",
    )

    /** The same pixel the renderer computes: EMU / EMU_PER_POINT * scale, at the default 2x. */
    private fun px(emu: Int): Int = (emu / SlideRect.EMU_PER_POINT * SlideRenderer.DEFAULT_SCALE).toInt()

    @Test
    fun theTabStaysInsideTheBoxItNamesAndOffBothNeighbours() {
        val result = SlideRenderer.render(deck())
        assertTrue(result.code, result.ok)
        assertEquals(1, result.pages.size)
        val bitmap = BitmapFactory.decodeFile(result.pages[0].file.absolutePath)

        val left = px(914400)
        val right = px(914400 + 1828800)
        val aboveTop = px(1000000)
        val pictureTop = px(1500000)
        val pictureBottom = px(2500000)
        val belowBottom = px(3000000)

        // The named box is the picture, so its tab exists: a page with no tab at all would pass the two
        // assertions below for the wrong reason.
        assertTrue(
            "the picture's tab is drawn outside its own box: it has entered the box above it",
            markPixels(bitmap, left, pictureTop, right, pictureBottom) > 0,
        )
        // The defect: a tab in the band above the picture is a tab inside the text box above it.
        assertEquals(
            "the tab entered the box above it",
            0,
            markPixels(bitmap, left, aboveTop, right, pictureTop),
        )
        // And the same for the box below, which is the other neighbour the band could reach.
        assertEquals(
            "the tab entered the box below it",
            0,
            markPixels(bitmap, left, pictureBottom, right, belowBottom),
        )
    }
}
