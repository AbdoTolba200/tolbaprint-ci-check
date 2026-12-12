package com.mtolba.printerhubpro.document

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Row 8.37: the deck the simulation lane built to make the app fail.
 *
 * row855-alternate-prefix.pptx is a real PowerPoint file whose presentation part binds the presentationml namespace to
 * the prefix `deck` instead of `p`. Every other part is byte-identical to its control deck: the slide parts, the
 * relationships and the drawings all keep the conventional spelling. LibreOffice exported four slides from it and
 * python-pptx counted four, while the production parser answered NO_SLIDES - which is the defect this row fixes.
 *
 * It is a separate file from Row8_37ReboundNamespaceTest because it is a binary and ships as its own patch: a fixture
 * the fixer built is a weaker witness than one built by someone who wanted the app to fail, and this is the only case
 * where the part that must be rewritten sits next to four parts that must come out untouched.
 *
 * What must turn it red: matching a literal prefix, or a canonicaliser that changes a part it did not need to.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row8_37RealReboundFixtureTest {

    @Before
    fun pointTheOutputSomewhereWritable() {
        System.setProperty(SlideRenderer.OUT_DIR_PROPERTY, File("build/slide-real-fixture").absolutePath)
    }

    private fun deck(): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/fixtures/row855-alternate-prefix.pptx")) {
            "fixture missing from the test classpath"
        }.use { it.readBytes() }

    @Test
    fun theDeckEveryOtherToolOpensReadsFourSlidesHereToo() {
        val slides = (PptxSlideReader.read(deck()) as PptxRead.Deck).slides
        assertEquals("four slides, not zero", 4, slides.size)
        assertEquals(listOf(1, 2, 3, 4), slides.map { it.number })
        assertEquals(
            listOf("ROW855-SLIDE-1", "ROW855-SLIDE-2", "ROW855-SLIDE-3", "ROW855-SLIDE-4"),
            slides.map { it.firstText },
        )
    }

    @Test
    fun andItConvertsToFourPages() {
        val pages = (SlidePdfWriter.compose(deck()) as SlidePdfWriter.Composition.Pages).pages
        assertEquals(4, pages.size)
        assertEquals(1, pages.first().cells.size)
    }
}
