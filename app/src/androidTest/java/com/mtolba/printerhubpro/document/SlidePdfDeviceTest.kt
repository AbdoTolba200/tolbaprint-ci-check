package com.mtolba.printerhubpro.document

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Row 8.55, patch 1c, the file half: device-gated on purpose.
 *
 * android.graphics.pdf.PdfDocument's constructor does not get a native document under Robolectric, so its first
 * startPage throws "document is closed!" and no JVM test can reach a page. That is why this file exists here instead
 * of in the unit tests: the composition - one page per slide, in order, each the slide's own size in points, each
 * carrying the same bitmap the PNGs come from - is proved in Row8_55SlidePdfTest on the JVM, and what only a real
 * Android runtime can add is the file itself: that it opens, that it has that many pages, and that every page carries
 * its image instead of being blank.
 *
 * Until an instrumented job runs in CI, this half of the row is open, with that reason written down rather than
 * papered over. The production carrier stays PdfDocument: it is native, it adds no dependency, and it is what ships.
 */
@RunWith(AndroidJUnit4::class)
class SlidePdfDeviceTest {

    @Test
    fun theWrittenFileOpensWithOnePagePerSlideEachCarryingItsImage() {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "slide-pdf-device")
        val out = File(dir, SlidePdfWriter.FILE_NAME)
        val result = SlidePdfWriter.write(deck(), out)
        assertTrue(result.code, result.ok)
        assertTrue("no PDF was written", out.length() > 0)
        assertEquals(3, result.pages)

        PDDocument.load(out).use { document ->
            assertEquals(3, document.numberOfPages)
            for (index in 0 until document.numberOfPages) {
                val page = document.getPage(index)
                // 12192000 EMU is 960 pt by 540 pt: the page is the slide, not a letter sheet with the slide on it.
                assertEquals("page ${index + 1} is not the slide's width", 960f, page.mediaBox.width, 0.5f)
                assertEquals("page ${index + 1} is not the slide's height", 540f, page.mediaBox.height, 0.5f)
                val resources = page.resources
                assertTrue("page ${index + 1} has no resources", resources != null)
                val images = resources.xObjectNames.count { resources.getXObject(it) is PDImageXObject }
                assertEquals("page ${index + 1} carries no image, so it is blank", 1, images)
            }
        }
    }

    private fun zip(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, c) in parts) {
                z.putNextEntry(ZipEntry(n))
                z.write(c.toByteArray())
                z.closeEntry()
            }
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
}
