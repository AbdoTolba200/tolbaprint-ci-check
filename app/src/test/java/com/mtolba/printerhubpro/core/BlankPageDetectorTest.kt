package com.mtolba.printerhubpro.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric only because android.graphics.Color is an Android class and its static
 * alpha/red/green/blue accessors are not mocked on a plain JVM. The decision under test is pure
 * Kotlin over an IntArray.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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
