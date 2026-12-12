package com.mtolba.printerhubpro.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Row 52.11: the photo is compared to something, and the three candidates come out of that comparison.
 *
 * The row's sentence: تصوير الجهاز، ثم مطابقة بصرية مع قاعدة صور الموديلات، وعرض أفضل ثلاثة مرشحين مع نسبة ثقة لكل
 * مرشح. The ordering and the clamp were already proved; what was absent is the matching, and this is its witness. The
 * images here are drawn in the test rather than taken from the catalogue on purpose: the witness is the comparison, and
 * a bundled photo would make the test pass or fail on the catalogue rather than on the code.
 *
 * Before [ModelImageFingerprint] existed this file did not compile - that is the red. After it, every case below is a
 * statement about the comparison, including the two that must NOT match.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row52_11VisualMatchTest {

    private fun draw(block: (Canvas) -> Unit): Bitmap {
        val bitmap = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        block(canvas)
        return bitmap
    }

    /** A printer-shaped silhouette: a wide body, a paper tray under it, a control panel on the right. */
    private fun printerBody(shift: Int = 0) = draw { c ->
        val paint = Paint().apply { color = Color.rgb(40, 40, 40) }
        c.drawRect(20f + shift, 70f, 160f + shift, 120f, paint)
        c.drawRect(35f + shift, 120f, 145f + shift, 140f, paint)
        c.drawRect(140f + shift, 50f, 160f + shift, 70f, paint)
    }

    /** A different shape entirely: a tall narrow box, the outline of a different class of device. */
    private fun notAPrinter() = draw { c ->
        val paint = Paint().apply { color = Color.rgb(40, 40, 40) }
        c.drawRect(70f, 20f, 110f, 160f, paint)
    }

    private fun ref(id: String, photo: Bitmap) = ModelImageFingerprint.ModelRef(
        modelId = id,
        name = id,
        imageId = "img-$id",
        imageIsExactModel = true,
        fingerprint = ModelImageFingerprint.of(photo),
    )

    @Test
    fun theSamePhotoMatchesItselfExactly() {
        val photo = ModelImageFingerprint.of(printerBody())
        assertEquals(1.0f, ModelImageFingerprint.similarity(photo, photo), 0.0001f)
    }

    @Test
    fun theSameDevicePhotographedAShadeOffCentreStillMatches() {
        val original = ModelImageFingerprint.of(printerBody())
        val nudged = ModelImageFingerprint.of(printerBody(shift = 3))
        val similarity = ModelImageFingerprint.similarity(original, nudged)
        assertTrue("a few pixels of framing must not break a match: $similarity", similarity >= ModelImageFingerprint.MATCH_BAND)
    }

    @Test
    fun aDifferentShapeDoesNotMatch() {
        val printer = ModelImageFingerprint.of(printerBody())
        val other = ModelImageFingerprint.of(notAPrinter())
        val similarity = ModelImageFingerprint.similarity(printer, other)
        assertTrue("a different outline must fall well below the match band: $similarity", similarity < ModelImageFingerprint.MATCH_BAND)
    }

    @Test
    fun theCatalogueIsRankedBestFirstAndCutToThree() {
        val photo = ModelImageFingerprint.of(printerBody())
        val models = listOf(
            ref("different", notAPrinter()),
            ref("nudged", printerBody(shift = 3)),
            ref("exact", printerBody()),
            ref("alsoDifferent", notAPrinter()),
        )
        val ranked = ModelImageFingerprint.rank(photo, models, limit = 3)
        assertEquals("the row asks for the best three", 3, ranked.size)
        assertEquals("exact", ranked.first().modelId)
        assertEquals(1.0f, ranked.first().confidence, 0.0001f)
        assertTrue(
            "confidences must come out in order",
            ranked.zipWithNext().all { (a, b) -> a.confidence >= b.confidence }
        )
    }

    @Test
    fun aPhotoThatSawNothingMatchesNothing() {
        val blank = draw { }
        val ranked = ModelImageFingerprint.rank(
            ModelImageFingerprint.of(blank),
            listOf(ref("exact", printerBody()), ref("other", notAPrinter())),
        )
        assertTrue("a covered lens must not produce candidates", ranked.isEmpty())
    }
}
