package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageFactsTest {

    @Test
    fun `standard sizes are named in both orientations`() {
        assertEquals("A4", PageSizeClassifier.classify(595, 842))
        assertEquals("A4", PageSizeClassifier.classify(842, 595))
        assertEquals("Letter", PageSizeClassifier.classify(612, 792))
        assertEquals("A5", PageSizeClassifier.classify(420, 595))
    }

    @Test
    fun `small rounding differences still match`() {
        assertEquals("A4", PageSizeClassifier.classify(596, 841))
    }

    @Test
    fun `an unknown size is not guessed`() {
        assertNull(PageSizeClassifier.classify(500, 500))
        assertNull(PageSizeClassifier.classify(0, 0))
        assertNull(PageSizeClassifier.classify(200, 900))
    }

    @Test
    fun `grey pixels are not colour`() {
        val grey = intArrayOf(0xFF000000.toInt(), 0xFF808080.toInt(), 0xFFFFFFFF.toInt())
        assertFalse(ColourSampleDetector.isColour(grey))
    }

    @Test
    fun `a single saturated pixel counts as colour`() {
        val pixels = intArrayOf(0xFF808080.toInt(), 0xFF1020F0.toInt())
        assertTrue(ColourSampleDetector.isColour(pixels))
    }

    @Test
    fun `transparent pixels are ignored`() {
        val pixels = intArrayOf(0x00FF0000, 0xFF404040.toInt())
        assertFalse(ColourSampleDetector.isColour(pixels))
    }
}
