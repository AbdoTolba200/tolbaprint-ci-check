package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Rows 8.37 and 8.39, the deck half: what a .pptx can give a preview offline, and what it cannot.
 *
 * The app has no slide renderer and this patch does not add one. It reads the pictures each slide embeds
 * (ppt/media via ppt/slides/_rels/slideN.xml.rels), in slide order, and reports honestly: a deck whose
 * slides are pictures is previewable, a deck built from text boxes is not, and a deck with a broken
 * reference says so instead of showing a blank page as if it were a slide.
 *
 * The mutation that must make these fail: returning every slide with an empty picture list (the
 * previewable case fails), sorting slides by name instead of by number (slide10 before slide2), or
 * dropping a picture whose media part is missing instead of counting it.
 *
 * The deck is built here rather than shipped: a binary fixture in the repo would be unreadable in review
 * and would hide exactly the structure this reads.
 */
class Row8_37PptxSlideMediaTest {

    private fun deck(slides: List<Int>, rels: Map<Int, String>, media: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for (n in slides) {
                zip.putNextEntry(ZipEntry("ppt/slides/slide$n.xml"))
                zip.write("<p:sld/>".toByteArray())
                zip.closeEntry()
            }
            for ((n, xml) in rels) {
                zip.putNextEntry(ZipEntry("ppt/slides/_rels/slide$n.xml.rels"))
                zip.write(xml.toByteArray())
                zip.closeEntry()
            }
            for ((path, body) in media) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun rels(vararg targets: String): String = buildString {
        append("""<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        targets.forEachIndexed { i, target ->
            append(
                """<Relationship Id="rId${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="$target"/>"""
            )
        }
        append("</Relationships>")
    }

    @Test
    fun `a deck whose slides are pictures is previewable, in slide order`() {
        val bytes = deck(
            slides = listOf(1, 2),
            rels = mapOf(1 to rels("../media/image1.png"), 2 to rels("../media/image2.png")),
            media = mapOf("ppt/media/image1.png" to "PNG-ONE", "ppt/media/image2.png" to "PNG-TWO")
        )
        val read = PptxSlideMedia.read(bytes)
        assertEquals(2, read.slideCount)
        assertTrue(read.previewable)
        assertEquals(2, read.slidesWithPictures)
        assertEquals(0, read.slidesWithoutPictures)
        assertEquals(1, read.slides[0].slideNumber)
        assertEquals("ppt/media/image1.png", read.slides[0].pictures.single().path)
        assertEquals("PNG-ONE", read.slides[0].pictures.single().bytes?.toString(Charsets.UTF_8))
        assertEquals("PNG-TWO", read.slides[1].pictures.single().bytes?.toString(Charsets.UTF_8))
    }

    @Test
    fun `a deck built from text boxes is not previewable and says so`() {
        // No rels at all: the slides carry shapes and text, so there is no picture to show. The screen's
        // absence sentence is the honest answer here, not a blank page standing in for a slide.
        val bytes = deck(slides = listOf(1, 2, 3), rels = emptyMap(), media = emptyMap())
        val read = PptxSlideMedia.read(bytes)
        assertEquals(3, read.slideCount)
        assertFalse(read.previewable)
        assertEquals(0, read.slidesWithPictures)
        assertEquals(3, read.slidesWithoutPictures)
        assertTrue(read.slides.all { it.pictures.isEmpty() })
    }

    @Test
    fun `one slide without a picture makes the whole deck not previewable`() {
        val bytes = deck(
            slides = listOf(1, 2),
            rels = mapOf(1 to rels("../media/image1.png")),
            media = mapOf("ppt/media/image1.png" to "PNG-ONE")
        )
        val read = PptxSlideMedia.read(bytes)
        assertFalse("half a deck previewed as the whole deck is the defect", read.previewable)
        assertEquals(1, read.slidesWithPictures)
        assertEquals(1, read.slidesWithoutPictures)
    }

    @Test
    fun `slides are ordered by number, not by file name`() {
        val bytes = deck(
            slides = listOf(10, 2, 1),
            rels = mapOf(1 to rels("../media/a.png"), 2 to rels("../media/b.png"), 10 to rels("../media/c.png")),
            media = mapOf("ppt/media/a.png" to "A", "ppt/media/b.png" to "B", "ppt/media/c.png" to "C")
        )
        val read = PptxSlideMedia.read(bytes)
        assertEquals(listOf(1, 2, 10), read.slides.map { it.slideNumber })
        assertEquals("A", read.slides[0].pictures.single().bytes?.toString(Charsets.UTF_8))
        assertEquals("C", read.slides[2].pictures.single().bytes?.toString(Charsets.UTF_8))
    }

    @Test
    fun `a picture the deck no longer holds is counted, not silently dropped`() {
        val bytes = deck(
            slides = listOf(1),
            rels = mapOf(1 to rels("../media/gone.png")),
            media = emptyMap()
        )
        val read = PptxSlideMedia.read(bytes)
        assertEquals(1, read.slides[0].pictures.size)
        assertNull(read.slides[0].pictures.single().bytes)
        assertEquals(1, read.missingPictures)
    }

    @Test
    fun `a slide with several pictures keeps them in rels order`() {
        val bytes = deck(
            slides = listOf(1),
            rels = mapOf(1 to rels("../media/first.png", "../media/second.png")),
            media = mapOf("ppt/media/first.png" to "1", "ppt/media/second.png" to "2")
        )
        val read = PptxSlideMedia.read(bytes)
        assertEquals(
            listOf("ppt/media/first.png", "ppt/media/second.png"),
            read.slides.single().pictures.map { it.path }
        )
    }

    @Test
    fun `a file that is not a deck is an empty deck, never an exception`() {
        val notAZip = "this is not a pptx".toByteArray()
        assertEquals(DeckMedia.EMPTY, PptxSlideMedia.read(notAZip))
        // A zip that is not a deck (a docx, say) has no slides: same answer.
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write("<w:document/>".toByteArray())
            zip.closeEntry()
        }
        assertEquals(DeckMedia.EMPTY, PptxSlideMedia.read(out.toByteArray()))
        assertFalse(DeckMedia.EMPTY.previewable)
    }
}
