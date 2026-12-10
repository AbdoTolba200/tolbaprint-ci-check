package com.mtolba.printerhubpro.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Row 8.55, first half: the geometry a renderer needs, read out of the file.
 *
 * These are JVM tests over bytes built in the test, so they prove the parse and nothing about drawing. The
 * drawing is 8.55-1b and its witness is the PDF one.
 */

private fun zip55(vararg parts: Pair<String, String>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { z ->
        for ((n, c) in parts) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
    }
    return out.toByteArray()
}

/** One text shape: box, solid fill, a centred white run and a right-aligned Arabic run. */
private val TITLE_SHAPE = """
<p:sp>
  <p:nvSpPr><p:cNvPr id="2" name="Title 1"/></p:nvSpPr>
  <p:spPr><a:xfrm><a:off x="914400" y="457200"/><a:ext cx="4572000" cy="914400"/></a:xfrm>
    <a:solidFill><a:srgbClr val="1F4E79"/></a:solidFill>
  </p:spPr>
  <p:txBody>
    <a:p><a:pPr algn="ctr"/><a:r><a:rPr sz="2400"><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill></a:rPr><a:t>Hello</a:t></a:r></a:p>
    <a:p><a:pPr algn="r"/><a:r><a:rPr sz="1800"/><a:t>مرحبا</a:t></a:r></a:p>
  </p:txBody>
</p:sp>
""".trimIndent()

private val PICTURE_SHAPE = """
<p:pic>
  <p:nvPicPr><p:cNvPr id="3" name="Picture 2"/></p:nvPicPr>
  <p:blipFill><a:blip r:embed="rId3"/></p:blipFill>
  <p:spPr><a:xfrm><a:off x="100" y="200"/><a:ext cx="300" cy="400"/></a:xfrm></p:spPr>
</p:pic>
""".trimIndent()

/** A group with a text shape inside it: the model does not draw groups, but it must keep the text. */
private val GROUP_SHAPE = """
<p:grpSp>
  <p:nvGrpSpPr><p:cNvPr id="4" name="Group 4"/></p:nvGrpSpPr>
  <p:grpSpPr><a:xfrm><a:off x="10" y="20"/><a:ext cx="30" cy="40"/></a:xfrm></p:grpSpPr>
  <p:sp><p:txBody><a:p><a:r><a:t>Grouped</a:t></a:r></a:p></p:txBody></p:sp>
</p:grpSp>
""".trimIndent()

private fun slide(body: String, show: Boolean = true): String =
    """<p:sld xmlns:p="x" xmlns:a="y" xmlns:r="z"${if (show) "" else " show=\"0\""}><p:cSld><p:spTree>$body</p:spTree></p:cSld></p:sld>"""

private fun deck55(sizeTag: String = """<p:sldSz cx="12192000" cy="6858000"/>"""): ByteArray = zip55(
    "ppt/presentation.xml" to """<p:presentation>$sizeTag<p:sldIdLst><p:sldId id="256" r:id="rId2"/><p:sldId id="257" r:id="rId1"/></p:sldIdLst></p:presentation>""",
    "ppt/_rels/presentation.xml.rels" to """<Relationships><Relationship Id="rId1" Type="x" Target="slides/slide1.xml"/><Relationship Id="rId2" Type="x" Target="slides/slide2.xml"/></Relationships>""",
    "ppt/slides/slide1.xml" to slide("$TITLE_SHAPE$PICTURE_SHAPE$GROUP_SHAPE"),
    "ppt/slides/slide2.xml" to slide(
        """
        <p:sp><p:nvSpPr><p:cNvPr id="5" name="Gradient 5"/></p:nvSpPr>
          <p:spPr><a:gradFill/></p:spPr>
          <p:txBody><a:p><a:r><a:t>Still readable</a:t></a:r></a:p></p:txBody></p:sp>
        <p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="6" name="Table 6"/></p:nvGraphicFramePr>
          <a:xfrm><a:off x="7" y="8"/><a:ext cx="9" cy="10"/></a:xfrm>
          <a:tbl><a:tr><a:tc><a:t>Cell</a:t></a:tc></a:tr></a:tbl></p:graphicFrame>
        """.trimIndent(),
        show = false,
    ),
)

class Row8_55SlideGeometryTest {

    private fun deck(): SlideGeometry.Deck = PptxSlideGeometryParser.parse(deck55()) as SlideGeometry.Deck

    @Test
    fun theSlideSizeComesFromTheFileAndTheOrderComesFromTheReader() {
        val d = deck()
        assertEquals(12192000, d.widthEmu)
        assertEquals(6858000, d.heightEmu)
        // presentation.xml lists rId2 first, and rId2 is slide2 - so the file order is not the deck order.
        assertEquals(listOf("ppt/slides/slide2.xml", "ppt/slides/slide1.xml"), d.slides.map { it.partName })
        assertEquals(listOf(1, 2), d.slides.map { it.number })
        assertEquals(listOf(true, false), d.slides.map { it.hidden })
        assertEquals(12192000, d.slides[0].widthEmu)
    }

    @Test
    fun everyShapeIsKeptInDocumentOrderWithItsBox() {
        val shapes = deck().slides[1].shapes
        assertEquals(3, shapes.size)
        assertTrue(shapes[0] is SlideShape.Text)
        assertTrue(shapes[1] is SlideShape.Picture)
        assertTrue(shapes[2] is SlideShape.Unmodelled)

        val title = shapes[0] as SlideShape.Text
        assertEquals("Title 1", title.name)
        assertEquals(SlideRect(914400, 457200, 4572000, 914400), title.rect)
        assertEquals(360f, title.rect.widthPt, 0.01f)
        assertEquals(72f, title.rect.heightPt, 0.01f)
    }

    @Test
    fun theSolidFillAndTheRunsCarryTheirColourAndSize() {
        val title = deck().slides[1].shapes[0] as SlideShape.Text
        assertEquals(0xFF1F4E79.toInt(), title.fillArgb)

        val first = title.paragraphs[0]
        assertEquals(SlideAlign.CENTER, first.align)
        assertEquals("Hello", first.text)
        assertEquals(24f, first.runs[0].sizePt)
        assertEquals(0xFFFFFFFF.toInt(), first.runs[0].colorArgb)

        val second = title.paragraphs[1]
        assertEquals(SlideAlign.RIGHT, second.align)
        assertEquals("مرحبا", second.text)
        assertEquals(18f, second.runs[0].sizePt)
        assertNull(second.runs[0].colorArgb)
    }

    @Test
    fun aPictureIsKeptByItsRelationshipId() {
        val pic = deck().slides[1].shapes[1] as SlideShape.Picture
        assertEquals("Picture 2", pic.name)
        assertEquals("rId3", pic.relId)
        assertEquals(SlideRect(100, 200, 300, 400), pic.rect)
        assertTrue(pic.notes.isEmpty())
    }

    @Test
    fun aGroupIsUnmodelledButItsTextIsKeptForTheApproximateMark() {
        val page = deck().slides[1]
        val group = page.shapes[2] as SlideShape.Unmodelled
        assertEquals("group shape", group.why)
        assertEquals(listOf("Grouped"), group.paragraphs.map { it.text })
        assertEquals(listOf("Group 4: group shape"), page.unmodelled)
        assertTrue(page.approximate)
    }

    @Test
    fun aShapeWithNoGeometrySaysSoInsteadOfClaimingAnEmptyBox() {
        val page = deck().slides[0]
        val gradient = page.shapes[0] as SlideShape.Text
        assertEquals(SlideRect.ZERO, gradient.rect)
        assertTrue(gradient.notes.contains("no explicit geometry, inherited from the layout"))
        assertTrue(gradient.notes.contains("gradient fill"))
        // The text is still there: a page we cannot draw fully still prints what it can read.
        assertEquals("Still readable", gradient.paragraphs[0].text)
        // The page holds two things the renderer cannot draw: this gradient-filled shape and the table
        // frame below it. Both are named, in document order, so the list catches one appearing or one
        // going missing.
        assertEquals(
            listOf(
                "Gradient 5: no explicit geometry, inherited from the layout, gradient fill",
                "Table 6: table or chart frame",
            ),
            page.unmodelled,
        )
    }

    @Test
    fun aTableFrameIsUnmodelledAndNamed() {
        val frame = deck().slides[0].shapes[1] as SlideShape.Unmodelled
        assertEquals("table or chart frame", frame.why)
        assertEquals(SlideRect(7, 8, 9, 10), frame.rect)
        assertTrue(deck().slides[0].unmodelled.any { it.startsWith("Table 6: table or chart frame") })
    }

    @Test
    fun aDeckWithNoSlideSizeFallsBackToTheFourByThreeDefault() {
        val d = PptxSlideGeometryParser.parse(deck55(sizeTag = "")) as SlideGeometry.Deck
        assertEquals(SlideGeometry.DEFAULT_WIDTH_EMU, d.widthEmu)
        assertEquals(SlideGeometry.DEFAULT_HEIGHT_EMU, d.heightEmu)
        assertEquals(SlideGeometry.DEFAULT_WIDTH_EMU, d.slides[0].widthEmu)
    }

    @Test
    fun aFileThatIsNotADeckFailsWithAReasonAndNeverThrows() {
        assertEquals(SlideGeometry.Failed("NOT_A_ZIP"), PptxSlideGeometryParser.parse(byteArrayOf(1, 2, 3)))
        assertEquals(
            SlideGeometry.Failed("NO_PRESENTATION_PART"),
            PptxSlideGeometryParser.parse(zip55("ppt/slides/slide1.xml" to slide(TITLE_SHAPE))),
        )
    }
}
