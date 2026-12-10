package com.mtolba.printerhubpro.document

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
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
 * Row 8.55's witness: the produced PDF is opened, its pages counted, its images counted, and a page with no image on
 * it is a failure. This is the check the row's own words ask for - a file that really came out with one page per
 * slide, not a function that could produce one.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row8_55SlidePdfTest {

    @Before
    fun pointTheOutputSomewhereWritable() {
        System.setProperty(SlideRenderer.OUT_DIR_PROPERTY, File("build/slide-render").absolutePath)
    }

    private fun zip(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, c) in parts) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    private fun slide(title: String) = """<p:sld xmlns:p="x" xmlns:a="y"><p:cSld><p:spTree>
        <p:sp><p:nvSpPr><p:cNvPr id="2" name="$title"/></p:nvSpPr>
          <p:spPr><a:xfrm><a:off x="914400" y="457200"/><a:ext cx="4572000" cy="914400"/></a:xfrm>
            <a:solidFill><a:srgbClr val="1F4E79"/></a:solidFill></p:spPr>
          <p:txBody><a:p><a:r><a:rPr sz="2400"><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill></a:rPr><a:t>$title</a:t></a:r></a:p></p:txBody>
        </p:sp></p:spTree></p:cSld></p:sld>"""

    private fun deck(): ByteArray = zip(
        "ppt/presentation.xml" to
            """<p:presentation><p:sldSz cx="12192000" cy="6858000"/><p:sldIdLst><p:sldId id="256" r:id="rId1"/><p:sldId id="257" r:id="rId2"/><p:sldId id="258" r:id="rId3"/></p:sldIdLst></p:presentation>""",
        "ppt/_rels/presentation.xml.rels" to
            """<Relationships><Relationship Id="rId1" Type="x" Target="slides/slide1.xml"/><Relationship Id="rId2" Type="x" Target="slides/slide2.xml"/><Relationship Id="rId3" Type="x" Target="slides/slide3.xml"/></Relationships>""",
        "ppt/slides/slide1.xml" to slide("One"),
        "ppt/slides/slide2.xml" to slide("Two"),
        "ppt/slides/slide3.xml" to slide("Three"),
    )

    @Test
    fun thePdfOpensAndHasOnePagePerSlideEachCarryingItsImage() {
        val result = SlidePdfWriter.write(deck())
        assertTrue(result.code, result.ok)
        val file = result.file!!
        assertTrue("no PDF was written", file.length() > 0)

        PDDocument.load(file).use { document ->
            assertEquals(3, document.numberOfPages)
            // 12192000 EMU is 960 pt by 540 pt: the page is the slide, not a letter sheet with the slide on it.
            for (index in 0 until document.numberOfPages) {
                val page = document.getPage(index)
                val box = page.mediaBox
                assertTrue("page ${index + 1} has no media box", box != null)
                assertEquals(960f, box!!.width, 0.5f)
                assertEquals(540f, box.height, 0.5f)
                val resources = page.resources
                assertTrue("page ${index + 1} has no resources", resources != null)
                val images = resources!!.xObjectNames.count { resources.getXObject(it) is PDImageXObject }
                assertEquals("page ${index + 1} carries no image, so it is blank", 1, images)
            }
            println("WITNESS_SLIDES slides=3 pages=${document.numberOfPages}")
        }
    }

    @Test
    fun aFileThatIsNotADeckWritesNoPdfAndSaysWhy() {
        val result = SlidePdfWriter.write(byteArrayOf(1, 2, 3))
        assertEquals("NOT_A_ZIP", result.code)
        assertTrue(!result.ok)
    }
}
