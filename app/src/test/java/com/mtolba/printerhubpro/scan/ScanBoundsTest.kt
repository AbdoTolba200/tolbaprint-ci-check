package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 16a item 2: caps, decode bounds, DPI and deadline. */
class ScanBoundsTest {

    @Test
    fun `a page above the cap is refused`() {
        assertTrue(ScanBounds.pageAllowed(1_000, 0))
        assertFalse(ScanBounds.pageAllowed(ScanBounds.MAX_PAGE_BYTES + 1, 0))
        assertFalse("negative size", ScanBounds.pageAllowed(-1, 0))
    }

    @Test
    fun `the whole job is capped, not just each page`() {
        assertFalse(ScanBounds.pageAllowed(ScanBounds.MAX_PAGE_BYTES, ScanBounds.MAX_JOB_BYTES))
    }

    @Test
    fun `a decompression bomb is refused`() {
        // 100000 x 100000 is 10 gigapixels from a tiny JPEG.
        assertFalse(ScanBounds.decodeAllowed(100_000, 100_000))
        assertTrue(ScanBounds.decodeAllowed(2480, 3508))
        assertFalse(ScanBounds.decodeAllowed(0, 3508))
    }

    @Test
    fun `dpi is taken from the scanner list when there is one`() {
        assertEquals(300, ScanBounds.resolveDpi(300, listOf(150, 300, 600)))
        assertEquals(150, ScanBounds.resolveDpi(200, listOf(150, 300)))
    }

    @Test
    fun `dpi is clamped when the scanner lists nothing`() {
        assertEquals(300, ScanBounds.resolveDpi(300, emptyList()))
        assertEquals(75, ScanBounds.resolveDpi(1, emptyList()))
        assertEquals(1200, ScanBounds.resolveDpi(99_999, emptyList()))
    }

    @Test
    fun `the deadline is enforced`() {
        assertFalse(ScanBounds.deadlinePassed(1_000, 5_000, 60_000))
        assertTrue(ScanBounds.deadlinePassed(1_000, 61_000, 60_000))
        assertFalse("no budget means no deadline", ScanBounds.deadlinePassed(1_000, 10_000_000, 0))
    }
}
