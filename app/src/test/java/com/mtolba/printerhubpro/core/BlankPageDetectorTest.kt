package com.mtolba.printerhubpro.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlankPageDetectorTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    @Test fun `all white and transparent pages are blank`() {
        assertTrue(BlankPageDetector.isBlank(IntArray(10_000) { white }))
        assertTrue(BlankPageDetector.isBlank(IntArray(10_000) { 0 }))
    }

    @Test fun `near white scanner noise is still blank`() {
        val noise = 0xFFF8F8F8.toInt()
        assertTrue(BlankPageDetector.isBlank(IntArray(10_000) { noise }))
    }

    @Test fun `a page with real ink is not blank`() {
        val px = IntArray(10_000) { white }
        for (i in 0 until 50) px[i] = black // 0.5% ink
        assertFalse(BlankPageDetector.isBlank(px))
    }

    @Test fun `empty input is never called blank`() {
        assertFalse(BlankPageDetector.isBlank(IntArray(0)))
    }
}
