package com.mtolba.printerhubpro.document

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
 * Row 8.37: a deck whose prefixes are spelled differently still reads and still converts.
 *
 * A namespace is identified by its URI, not by the prefix a writer chose, so `<pre:sldId>` bound to the presentationml
 * URI is the same element as `<p:sldId>`. Both readers used to match the conventional prefixes literally, which made the
 * app answer NO_SLIDES for a file that opens in every other tool - and gave the person no way to tell whether the file
 * or the app was at fault. These cases are decks, not unit tests of the resolver, because the defect was only ever
 * visible through a whole file.
 *
 * The witness set, named:
 *  1. a deck whose presentation part and slide parts are both rebound (`pre`/`dr`/`rel`);
 *  2. a deck whose presentation part alone is rebound and whose slide parts keep the conventional spelling - the shape
 *     of the simulation lane's row855-alternate-prefix.pptx, where an over-eager canonicaliser would touch parts it had
 *     no reason to. That real file was checked by hand against the resolver: four sldIds in order (rId7, rId8, rId9,
 *     rIdSlideWire4), four slide parts byte-identical after canonicalisation, text markers ROW855-SLIDE-1 to -4. It is
 *     a binary, so it ships as its own optional patch rather than inside this one;
 *  3. the collision case, where `p` is bound to the drawingml URI and `a` to the presentationml one - the case a
 *     single-pass rewrite corrupts.
 * Plus: a slide whose own text is `p:sldId` (text is never rewritten), and idempotence with byte-identity for a part
 * that needed no change.
 *
 * What must turn them red: matching a literal prefix (1-3), a single-pass rewrite (3), rewriting text instead of QNames
 * (4), or a canonicaliser that touches a part it did not need to (5).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row8_37ReboundNamespaceTest {

    private val presentation = OoxmlNamespaces.PRESENTATION
    private val drawing = OoxmlNamespaces.DRAWING
    private val relationships = OoxmlNamespaces.RELATIONSHIPS

    @Before
    fun pointTheOutputSomewhereWritable() {
        System.setProperty(SlideRenderer.OUT_DIR_PROPERTY, File("build/slide-namespace-test").absolutePath)
    }

    private fun zip(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, c) in parts) {
                z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun rels(count: Int) = buildString {
        append("<Relationships>")
        for (i in 1..count) {
            append("""<Relationship Id="rId$i" Type="x" Target="slides/slide$i.xml"/>""")
        }
        append("</Relationships>")
    }

    /** A deck whose presentation part and slide parts use the given prefixes for the three namespaces. */
    private fun deck(
        presentationPrefix: String = "p",
        drawingPrefix: String = "a",
        relationshipsPrefix: String = "r",
        presentationUri: String = presentation,
        drawingUri: String = drawing,
        relationshipsUri: String = relationships,
        slideTexts: List<String> = listOf("One", "Two", "Three", "Four"),
        hiddenSlide: Int? = null,
    ): ByteArray {
        val p = presentationPrefix
        val a = drawingPrefix
        val r = relationshipsPrefix
        val ns = """xmlns:$p="$presentationUri" xmlns:$a="$drawingUri" xmlns:$r="$relationshipsUri""""
        val ids = (1..slideTexts.size).joinToString("") { i -> """<$p:sldId id="${255 + i}" $r:id="rId$i"/>""" }
        val pres = """<$p:presentation $ns><$p:sldSz cx="12192000" cy="6858000"/><$p:sldIdLst>$ids</$p:sldIdLst></$p:presentation>"""
        val slides = slideTexts.mapIndexed { index, text ->
            val show = if (hiddenSlide == index + 1) """ show="0"""" else ""
            "ppt/slides/slide${index + 1}.xml" to """<$p:sld $ns$show><$p:cSld><$p:spTree>
                <$p:sp><$p:nvSpPr><$p:cNvPr id="2" name="$text"/></$p:nvSpPr>
                  <$p:spPr><$a:xfrm><$a:off x="914400" y="457200"/><$a:ext cx="4572000" cy="914400"/></$a:xfrm>
                    <$a:solidFill><$a:srgbClr val="1F4E79"/></$a:solidFill></$p:spPr>
                  <$p:txBody><$a:p><$a:r><$a:rPr sz="2400"><$a:solidFill><$a:srgbClr val="FFFFFF"/></$a:solidFill></$a:rPr><$a:t>$text</$a:t></$a:r></$a:p></$p:txBody>
                </$p:sp></$p:spTree></$p:cSld></$p:sld>"""
        }
        return zip(
            "ppt/presentation.xml" to pres,
            "ppt/_rels/presentation.xml.rels" to rels(slideTexts.size),
            *slides.toTypedArray(),
        )
    }

    private fun read(deck: ByteArray): List<SlideInfo> =
        (PptxSlideReader.read(deck) as PptxRead.Deck).slides

    private fun pages(deck: ByteArray): List<SlidePdfWriter.Page> =
        (SlidePdfWriter.compose(deck) as SlidePdfWriter.Composition.Pages).pages

    @Test
    fun theConventionalSpellingStillReadsAndConverts() {
        val deck = deck()
        val slides = read(deck)
        assertEquals(4, slides.size)
        assertEquals(listOf(1, 2, 3, 4), slides.map { it.number })
        assertEquals(listOf("One", "Two", "Three", "Four"), slides.map { it.firstText })
        assertEquals(4, pages(deck).size)
    }

    @Test
    fun aDeckThatSpellsThePrefixesDifferentlyStillReadsAndConverts() {
        val deck = deck(
            presentationPrefix = "pre",
            drawingPrefix = "dr",
            relationshipsPrefix = "rel",
            slideTexts = listOf("One", "Two", "Three", "Four"),
            hiddenSlide = 2,
        )
        val slides = read(deck)
        assertEquals("four slides, not zero", 4, slides.size)
        assertEquals(listOf("One", "Two", "Three", "Four"), slides.map { it.firstText })
        assertEquals("the hidden flag comes from the slide root", listOf(false, true, false, false), slides.map { it.hidden })
        val pages = pages(deck)
        assertEquals("and it still converts", 4, pages.size)
        assertEquals(960, pages.first().widthPt)
        assertEquals(1, pages.first().cells.size)
    }

    @Test
    fun onlyThePresentationPartReboundIsAlsoAFullDeck() {
        // The simulation lane's case: presentation.xml rebinds its prefixes, the slide parts keep the conventional ones.
        val deck = zip(
            "ppt/presentation.xml" to """<pre:presentation xmlns:pre="$presentation" xmlns:dr="$drawing" xmlns:rel="$relationships">
                <pre:sldSz cx="12192000" cy="6858000"/>
                <pre:sldIdLst><pre:sldId id="256" rel:id="rId1"/><pre:sldId id="257" rel:id="rId2"/></pre:sldIdLst>
            </pre:presentation>""",
            "ppt/_rels/presentation.xml.rels" to rels(2),
            "ppt/slides/slide1.xml" to """<p:sld xmlns:p="$presentation" xmlns:a="$drawing" xmlns:r="$relationships">
                <p:cSld><p:spTree><p:sp><p:nvSpPr><p:cNvPr id="2" name="A"/></p:nvSpPr>
                <p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="100" cy="100"/></a:xfrm></p:spPr>
                <p:txBody><a:p><a:r><a:t>First</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>""",
            "ppt/slides/slide2.xml" to """<p:sld xmlns:p="$presentation" xmlns:a="$drawing" xmlns:r="$relationships">
                <p:cSld><p:spTree><p:sp><p:nvSpPr><p:cNvPr id="2" name="B"/></p:nvSpPr>
                <p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="100" cy="100"/></a:xfrm></p:spPr>
                <p:txBody><a:p><a:r><a:t>Second</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>""",
        )
        assertEquals(listOf("First", "Second"), read(deck).map { it.firstText })
        assertEquals(2, pages(deck).size)
    }

    @Test
    fun thePrefixesMayBeSwappedAndTheDeckStillReads() {
        // p bound to drawingml, a bound to presentationml: the case a single-pass rewrite corrupts.
        val deck = deck(
            presentationPrefix = "a",
            drawingPrefix = "p",
            relationshipsPrefix = "r",
            slideTexts = listOf("One", "Two"),
        )
        val slides = read(deck)
        assertEquals(2, slides.size)
        assertEquals(listOf("One", "Two"), slides.map { it.firstText })
        assertEquals(2, pages(deck).size)
    }

    @Test
    fun theTextOfASlideIsNeverRewrittenEvenWhenItLooksLikeAPrefix() {
        val deck = deck(
            presentationPrefix = "pre",
            drawingPrefix = "dr",
            relationshipsPrefix = "rel",
            slideTexts = listOf("p:sldId", "a:t"),
        )
        assertEquals(
            "a slide's own words are its words, not QNames",
            listOf("p:sldId", "a:t"),
            read(deck).map { it.firstText },
        )
    }

    @Test
    fun aPartThatAlreadyUsesTheConventionalPrefixesComesBackByteIdenticalAndTwiceIsOnce() {
        val conventional = """<p:presentation xmlns:p="$presentation" xmlns:a="$drawing" xmlns:r="$relationships"><p:sldSz cx="1" cy="2"/></p:presentation>"""
        assertEquals("nothing to resolve, nothing changed", conventional, OoxmlNamespaces.canonical(conventional))

        val rebound = """<pre:presentation xmlns:pre="$presentation" xmlns:dr="$drawing" xmlns:rel="$relationships">
            <pre:sldSz cx="1" cy="2"/><pre:sldIdLst><pre:sldId id="256" rel:id="rId1"/></pre:sldIdLst>
        </pre:presentation>"""
        val once = OoxmlNamespaces.canonical(rebound)
        assertTrue("it did resolve something", once != rebound)
        assertTrue(once.contains("<p:sldId"))
        assertTrue(once.contains("r:id="))
        assertEquals("applying it twice must be applying it once", once, OoxmlNamespaces.canonical(once))
        assertTrue("the declaration keeps the writer's own prefix", once.contains("xmlns:pre="))
        assertTrue("while the element it declares is canonical", once.contains("<p:presentation "))
    }
}
