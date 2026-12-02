package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §8.23: a camera photo is sampled while decoding, never decoded whole onto one page. */
class ImageDownsamplerTest {

    @Test
    fun `a normal photo at a4 needs no sampling`() {
        assertEquals(1, ImageDownsampler.sampleSizeFor(4032, 3024, 595, 842))
    }

    @Test
    fun `a very large photo is sampled down but stays above 300 dpi`() {
        val sample = ImageDownsampler.sampleSizeFor(10000, 8000, 595, 842)
        assertEquals(2, sample)
        assertTrue(10000 / (sample * 2) >= ImageDownsampler.targetPixels(595))
    }

    @Test
    fun `a small image is never upsampled`() {
        assertEquals(1, ImageDownsampler.sampleSizeFor(300, 200, 595, 842))
    }

    @Test
    fun `a broken header falls back to no sampling instead of dividing by zero`() {
        assertEquals(1, ImageDownsampler.sampleSizeFor(0, 0, 595, 842))
    }

    @Test
    fun `the target for a4 is the 300 dpi pixel count`() {
        assertEquals(2479, ImageDownsampler.targetPixels(595))
        assertEquals(3508, ImageDownsampler.targetPixels(842))
    }
}
