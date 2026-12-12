package com.mtolba.printerhubpro.camera

import android.graphics.Bitmap

/**
 * One stored picture of a model, as the catalogue knows it. [imageId] is null when the model has no picture at all, and
 * [imageIsExactModel] is false when the picture belongs to a near model - the same flag [ModelCandidate] carries out.
 */
data class ModelImage(
    val modelId: String,
    val name: String,
    val imageId: String?,
    val imageIsExactModel: Boolean,
)

/** Where a stored model picture comes from: bundled asset, file, cache. Null when it cannot be read. */
fun interface ModelImageLoader {
    fun imageFor(imageId: String): Bitmap?
}

/**
 * Row 52.11, the catalogue side: the stored model images, hashed once and kept.
 *
 * [ModelImageFingerprint] can compare a photo to a hash; something has to turn the catalogue into hashes, and doing that
 * on every photo would decode and shrink the whole catalogue each time the person taps the shutter. So it is done on
 * first use and cached for the life of the catalogue object.
 *
 * An empty catalogue is a normal state, not a failure: before the model images exist there is nothing to match against,
 * and the screen must show no candidates rather than an error. A picture that cannot be decoded is skipped for the same
 * reason - one unreadable file may not cost the person the other models - and it is logged, because a catalogue image
 * that silently stops loading is a defect somebody has to see.
 *
 * This class holds no Android context and no I/O of its own: the caller supplies [load], so the catalogue can be tested
 * with drawn bitmaps and wired to assets, files or a download cache without changing anything here.
 */
class ModelImageCatalogue(
    private val entries: List<ModelImage>,
    private val load: ModelImageLoader,
) {
    @Volatile
    private var cached: List<ModelImageFingerprint.ModelRef>? = null

    /** The catalogue as comparable hashes. Built once, then reused. */
    fun refs(): List<ModelImageFingerprint.ModelRef> =
        cached ?: synchronized(this) { cached ?: build().also { cached = it } }

    /** The photo scored against the whole catalogue, best first, cut to [limit]. */
    fun match(photo: Bitmap, limit: Int = ModelIdentificationSession.MAX_CANDIDATES): List<ModelCandidate> =
        ModelImageFingerprint.rank(ModelImageFingerprint.of(photo), refs(), limit)

    private fun build(): List<ModelImageFingerprint.ModelRef> = entries.mapNotNull { entry ->
        val imageId = entry.imageId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val image = try {
            load.imageFor(imageId)
        } catch (e: Throwable) {
            android.util.Log.w("ModelCatalogue", "model image did not load: ${e.javaClass.simpleName}")
            null
        } ?: return@mapNotNull null
        ModelImageFingerprint.ModelRef(
            modelId = entry.modelId,
            name = entry.name,
            imageId = imageId,
            imageIsExactModel = entry.imageIsExactModel,
            fingerprint = ModelImageFingerprint.of(image),
        )
    }
}
