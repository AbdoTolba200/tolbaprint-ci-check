package com.mtolba.printerhubpro.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StillPhotoTest {
    @Test fun smallPhotoIsNotShrunk() = assertEquals(1, StillPhoto.sampleSize(1600, 1200))

    @Test fun exactlyAtTheCapIsNotShrunk() = assertEquals(1, StillPhoto.sampleSize(2560, 1920))

    @Test fun phonePhotoIsHalved() = assertEquals(2, StillPhoto.sampleSize(4000, 3000))

    @Test fun hugePhotoIsQuartered() = assertEquals(4, StillPhoto.sampleSize(9000, 6000))

    @Test fun portraitUsesTheLongSide() = assertEquals(2, StillPhoto.sampleSize(3000, 4000))

    @Test fun emptyImageIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { StillPhoto.sampleSize(0, 100) }
    }

    @Test fun exifOrientationMapsToUprightRotation() {
        assertEquals(0, StillPhoto.rotationDegrees(1))
        assertEquals(180, StillPhoto.rotationDegrees(3))
        assertEquals(90, StillPhoto.rotationDegrees(6))
        assertEquals(270, StillPhoto.rotationDegrees(8))
        assertEquals(0, StillPhoto.rotationDegrees(0))
    }
}
