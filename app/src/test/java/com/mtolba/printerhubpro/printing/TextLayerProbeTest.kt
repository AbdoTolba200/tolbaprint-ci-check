package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 7e P1: the text-layer probe answers three ways and never claims "scanned" without evidence. */
class TextLayerProbeTest {

    @Test
    fun `fonts found means there is a text layer`() {
        assertEquals(
            TextLayerProbe.TextLayer.FONTS_PRESENT,
            TextLayerProbe.classify(foundFont = true)
        )
    }

    @Test
    fun `object streams hide fonts, so the answer is unknown`() {
        assertEquals(
            TextLayerProbe.TextLayer.UNKNOWN,
            TextLayerProbe.classify(foundObjectStream = true)
        )
    }

    @Test
    fun `encrypted files are unknown`() {
        assertEquals(TextLayerProbe.TextLayer.UNKNOWN, TextLayerProbe.classify(encrypted = true))
    }

    @Test
    fun `hitting the byte cap is unknown, not no-text`() {
        assertEquals(TextLayerProbe.TextLayer.UNKNOWN, TextLayerProbe.classify(hitByteCap = true))
    }

    @Test
    fun `a read error is unknown`() {
        assertEquals(TextLayerProbe.TextLayer.UNKNOWN, TextLayerProbe.classify(readError = true))
    }

    @Test
    fun `only a complete read with nothing found is no text layer`() {
        assertEquals(TextLayerProbe.TextLayer.NO_TEXT_LAYER, TextLayerProbe.classify())
    }

    @Test
    fun `colour count needs every page sampled and rendered`() {
        assertEquals(2, ColourSampleAggregator.colourPages(listOf(true, false, true), 3, 3))
        assertNull("unsampled pages", ColourSampleAggregator.colourPages(listOf(true, false), 2, 5))
        assertNull("a page that did not render", ColourSampleAggregator.colourPages(listOf(true, null), 2, 2))
        assertEquals(0, ColourSampleAggregator.colourPages(listOf(false, false), 2, 2))
    }

    @Test
    fun `an unknown page size is reported as unknown, not as a second size`() {
        val facts = DocumentFacts(
            totalPages = 3,
            pageSizes = listOf("A4", "A4", UNKNOWN_PAGE_SIZE)
        )
        val estimate = DocumentPlanEstimator.estimate(facts)
        assertEquals(0, estimate.warnings.count { it.code == "MIXED_PAGE_SIZES" })
        assertEquals(1, estimate.warnings.count { it.code == "PAGE_SIZE_UNKNOWN" })
    }

    @Test
    fun `a genuinely mixed document still warns`() {
        val facts = DocumentFacts(totalPages = 2, pageSizes = listOf("A4", "Letter"))
        val estimate = DocumentPlanEstimator.estimate(facts)
        assertEquals(1, estimate.warnings.count { it.code == "MIXED_PAGE_SIZES" })
    }
}
