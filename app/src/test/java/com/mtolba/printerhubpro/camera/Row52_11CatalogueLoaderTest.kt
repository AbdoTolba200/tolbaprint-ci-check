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
 * Row 52.11, the catalogue half: the stored images become hashes once, and an absent or broken catalogue still lets the
 * screen show nothing instead of an error.
 *
 * Before [ModelImageCatalogue] existed there was no way to match a photo against the catalogue at all, so this file did
 * not compile - that is the red. What must turn it red now: hashing the catalogue on every match (the read count
 * assertion), throwing on an empty or unreadable catalogue, or losing the rest of the catalogue to one bad image.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class Row52_11CatalogueLoaderTest {

    private fun draw(block: (Canvas) -> Unit): Bitmap {
        val bitmap = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        block(canvas)
        return bitmap
    }

    private fun printerBody(): Bitmap = draw { c ->
        val paint = Paint().apply { color = Color.rgb(40, 40, 40) }
        c.drawRect(20f, 70f, 160f, 120f, paint)
        c.drawRect(35f, 120f, 145f, 140f, paint)
        c.drawRect(140f, 50f, 160f, 70f, paint)
    }

    private fun notAPrinter(): Bitmap = draw { c ->
        val paint = Paint().apply { color = Color.rgb(40, 40, 40) }
        c.drawRect(70f, 20f, 110f, 160f, paint)
    }

    private class CountingLoader(private val images: Map<String, Bitmap?>) : ModelImageLoader {
        val asked = mutableListOf<String>()
        override fun imageFor(imageId: String): Bitmap? {
            asked += imageId
            return images[imageId]
        }
    }

    @Test
    fun anEmptyCatalogueMatchesNothingAndAsksForNoImage() {
        val loader = CountingLoader(emptyMap())
        val catalogue = ModelImageCatalogue(emptyList(), loader)
        assertEquals(emptyList<ModelImageFingerprint.ModelRef>(), catalogue.refs())
        assertTrue(catalogue.match(printerBody()).isEmpty())
        assertTrue("nothing to load, nothing asked for: ${loader.asked}", loader.asked.isEmpty())
    }

    @Test
    fun eachCatalogueImageIsHashedOnceHoweverManyPhotosArrive() {
        val loader = CountingLoader(mapOf("img-a" to printerBody(), "img-b" to notAPrinter()))
        val catalogue = ModelImageCatalogue(
            listOf(
                ModelImage("m-a", "A", "img-a", true),
                ModelImage("m-b", "B", "img-b", false),
            ),
            loader,
        )
        catalogue.match(printerBody())
        catalogue.match(notAPrinter())
        catalogue.match(printerBody())
        assertEquals("two images, three photos, two reads", 2, loader.asked.size)
    }

    @Test
    fun anUnreadableImageIsSkippedAndTheRestOfTheCatalogueStillMatches() {
        val loader = CountingLoader(
            mapOf("img-a" to printerBody(), "img-broken" to null, "img-c" to notAPrinter())
        )
        val catalogue = ModelImageCatalogue(
            listOf(
                ModelImage("m-a", "A", "img-a", true),
                ModelImage("m-broken", "Broken", "img-broken", true),
                ModelImage("m-null", "No picture", null, true),
                ModelImage("m-c", "C", "img-c", false),
            ),
            loader,
        )
        val refs = catalogue.refs()
        assertEquals("two of four entries have a usable picture", 2, refs.size)
        assertTrue(refs.none { it.modelId == "m-broken" || it.modelId == "m-null" })
        assertEquals(2, catalogue.match(printerBody()).size)
    }

    @Test
    fun theSameShapeComesBackFirstWithItsOwnPictureFlag() {
        val loader = CountingLoader(mapOf("img-a" to printerBody(), "img-c" to notAPrinter()))
        val catalogue = ModelImageCatalogue(
            listOf(
                ModelImage("m-c", "C", "img-c", false),
                ModelImage("m-a", "A", "img-a", true),
            ),
            loader,
        )
        val ranked = catalogue.match(printerBody())
        assertEquals("m-a", ranked.first().modelId)
        assertEquals(1.0f, ranked.first().confidence, 0.0001f)
        assertTrue("the picture flag must survive the ranking", ranked.first().imageIsExactModel)
    }
}
