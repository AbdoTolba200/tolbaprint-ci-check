package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Test

class HeicToJpegConverterTest {
    @Test fun `sample size keeps the longest side within the cap`() {
        assertEquals(1, HeicToJpegConverter.sampleSizeFor(4000, 3000))
        assertEquals(2, HeicToJpegConverter.sampleSizeFor(8000, 6000))
        assertEquals(4, HeicToJpegConverter.sampleSizeFor(16000, 12000))
        assertEquals(1, HeicToJpegConverter.sampleSizeFor(0, 0))
    }
}
