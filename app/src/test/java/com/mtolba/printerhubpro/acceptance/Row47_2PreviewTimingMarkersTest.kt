package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.data.PreviewTimingMarkers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Tests the clock only, with an injected time source. It says nothing about real preview speed.
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row47_2PreviewTimingMarkersTest {

    @Test
    fun elapsedIsDrawnMinusPickedAndLoggedOnce() {
        var t = 5_000L
        val lines = mutableListOf<String>()
        val m = PreviewTimingMarkers(nowMs = { t }, sink = { lines += it })
        m.picked()
        t = 5_640L
        assertEquals(640L, m.firstPageDrawn())
        assertNull("second draw without a new pick is ignored", m.firstPageDrawn())
        assertEquals(listOf("PREVIEW_PICKED", "PREVIEW_FIRST_PAGE_DRAWN elapsedMs=640"), lines)
    }

    @Test
    fun drawnWithoutPickIsNull() {
        val m = PreviewTimingMarkers(nowMs = { 1L }, sink = {})
        assertNull(m.firstPageDrawn())
    }
}
