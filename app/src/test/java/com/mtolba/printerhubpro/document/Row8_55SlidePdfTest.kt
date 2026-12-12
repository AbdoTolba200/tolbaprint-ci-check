package com.mtolba.printerhubpro.document

import android.graphics.BitmapFactory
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
 * Row 8.55, patch 1c, the half a JVM can witness: the composition.
 *
 * One page per slide, in deck order, each page the slide's own size in points, each page carrying the same bitmap the
 * PNGs came from. That is pure logic over the model plus the renderer, so it is proved here.
 *
 * The other half - the file itself: it opens, it has that many pages, each page carries its image, no page is blank -
 * cannot be proved here and is not pretended to be. android.graphics.pdf.PdfDocument's constructor gets no native
 * document under Robolectric, so its first startPage throws "document is closed!" before a page exists. That half
 * lives in app/src/androidTest as SlidePdfDeviceTest, which is device-gated: until an instrumented job runs it, the
 * file half of this row is open, and the row says so.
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
    fun theCompositionIsOnePagePerSlideInOrderAtTheSlidesOwnSize() {
        val composed = SlidePdfWriter.compose(deck())
        assertTrue("the deck was refused: $composed", composed is SlidePdfWriter.Composition.Pages)
        val pages = (composed as SlidePdfWriter.Composition.Pages).pages
        val rendered = SlideRenderer.render(deck())
        try {
            assertTrue(rendered.code, rendered.ok)
            assertEquals(3, pages.size)
            // Deck order, not file order and not a set: page 1 is the first slide.
            assertEquals(listOf(1, 2, 3), pages.map { it.number })
            // 12192000 EMU is 960 pt by 540 pt: the page is the slide, not a letter sheet with the slide on it.
            assertEquals(listOf(960, 960, 960), pages.map { it.widthPt })
            assertEquals(listOf(540, 540, 540), pages.map { it.heightPt })

            // Each page carries the same bitmap the PNGs come from: same size, same pixels at the fill and, on the
            // page that lost something, same band along the bottom. One drawing path, so the two cannot disagree.
            for ((index, page) in pages.withIndex()) {
                val png = BitmapFactory.decodeFile(rendered.pages[index].file.absolutePath)
                assertEquals(png.width, page.cells.single().bitmap.width)
                assertEquals(png.height, page.cells.single().bitmap.height)
                assertEquals(
                    "page ${index + 1} does not carry the title box's fill",
                    png.getPixel(400, 200),
                    page.cells.single().bitmap.getPixel(400, 200),
                )
                assertEquals(
                    "page ${index + 1} does not carry the same bottom band",
                    png.getPixel(4, png.height - 4),
                    page.cells.single().bitmap.getPixel(4, page.cells.single().bitmap.height - 4),
                )
            }
        } finally {
            pages.forEach { page -> page.cells.forEach { cell -> cell.bitmap.recycle() } }
        }
    }

    @Test
    fun aFileThatIsNotADeckWritesNoPdfAndSaysWhy() {
        val composed = SlidePdfWriter.compose(byteArrayOf(1, 2, 3))
        assertEquals("NOT_A_ZIP", (composed as SlidePdfWriter.Composition.Refused).code)
        val result = SlidePdfWriter.write(byteArrayOf(1, 2, 3))
        assertEquals("NOT_A_ZIP", result.code)
        assertTrue(!result.ok)
    }
}
