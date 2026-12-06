package com.mtolba.printerhubpro.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Row52_3CropBeforeOcrTest {
    @Test
    fun cropConvertsFractionsToPixels() {
        val px = ScreenCrop.toPixels(1000, 2000, NormRect(0.1f, 0.25f, 0.6f, 0.5f))!!
        assertEquals(PixelRect(100, 500, 600, 1000), px)
    }

    @Test
    fun noCropTinyCropOrInvalidCropGivesNull() {
        assertNull(ScreenCrop.toPixels(1000, 1000, null))
        assertNull(ScreenCrop.toPixels(1000, 1000, NormRect(0.1f, 0.1f, 0.12f, 0.12f)))
        assertNull(ScreenCrop.toPixels(1000, 1000, NormRect(0.6f, 0.1f, 0.2f, 0.5f)))
        assertNull(ScreenCrop.toPixels(1000, 1000, NormRect(0f, 0f, 1.2f, 0.5f)))
    }
}
