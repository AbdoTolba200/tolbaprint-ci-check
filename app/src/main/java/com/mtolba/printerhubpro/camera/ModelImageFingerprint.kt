package com.mtolba.printerhubpro.camera

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Row 52.11: what makes one photo of a printer comparable to another.
 *
 * The row asks for a visual match against a set of model images, and until this file there was nothing to compare
 * with: [ModelIdentificationSession] ranked candidates a caller had to score itself. A difference hash is the smallest
 * thing that answers "is this the same shape" without a model file, a network call or a bundled library: shrink the
 * photo to 9x8 and record, for each of the 64 neighbouring pairs, whether the left pixel is darker than the right. The
 * result is 64 bits that survive re-encoding, a small exposure change and a different camera, and that change when the
 * device's outline changes - the only thing a photo of a printer can honestly tell us.
 *
 * What it cannot do, and does not pretend to: it cannot tell a LaserJet Pro M404dn from an M404dw. Those differ by a
 * duplex unit a phone photo rarely resolves, so a match here is a shape match, and [ModelCandidate] already carries
 * [ModelCandidate.imageIsExactModel] so the screen can say so. Two models sharing a shell hash almost identically and
 * will tie at the top of the list; that is the ceiling of this method, and the screen's "this picture may be a nearby
 * model" line is what keeps a tie from reading as an answer.
 *
 * The numbers in here are this build's, not the spec's. [MATCH_BAND] and [MIN_CONTRAST] were chosen here because the
 * spec states the row's intent (best three, a confidence each) and no threshold, and a threshold invented silently is
 * worse than one written down. [MIN_CONTRAST] is the one that matters: a flat frame hashes to all-zero bits, and an
 * all-zero model image hashes the same way, so without it a covered lens would match every white printer at 1.0 - a
 * silent wrong answer rather than a low score.
 *
 * Changing how a ranking is ordered is a change to everything that reads it, so every file that mentions these types was
 * read before this patch, and this is the list:
 *  - ModelImageFingerprint.kt - the type itself; the tie-break lives here.
 *  - ModelImageCatalogue.kt - calls [rank] and holds [ModelRef]. Signatures unchanged, no edit.
 *  - ModelIdentification.kt - defines [ModelCandidate] and the session that clamps and cuts it to three. The candidate's
 *    shape is unchanged, no edit.
 *  - ModelConfirmGate.kt - builds a session from candidates. No edit.
 *  - Row52_11CatalogueLoaderTest.kt - its fixtures never tie. No edit.
 *  - Row52CameraTests.kt, Row52AcceptanceTests.kt, Row52_11ModelConfirmGateTest.kt - pass explicit confidences into the
 *    session and never call [rank]. No edit.
 *  - The Dart ModelCandidate in flutter_ui/lib/src/models/model_match.dart is a different type for the label matcher.
 *    This file does not touch it.
 */
object ModelImageFingerprint {

    /**
     * The hash: 64 comparisons, row by row, least significant bit first, plus the contrast the grid actually carried.
     * [contrast] is what separates "a photo of a white printer on a white desk" from "a lens that saw nothing": both
     * can hash to the same bits, and only the second one may not be matched.
     */
    data class Fingerprint(val bits: Long, val contrast: Int)

    /** One stored model image, already hashed, with what the catalogue knows about it. */
    data class ModelRef(
        val modelId: String,
        val name: String,
        val imageId: String?,
        val imageIsExactModel: Boolean,
        val fingerprint: Fingerprint,
    )

    /**
     * The fingerprint of [photo]. A photo smaller than the grid is scaled up rather than refused: a thumbnail is still
     * a shape, and refusing it would mean a device that reports only small images could never be matched.
     */
    fun of(photo: Bitmap): Fingerprint {
        val scaled = Bitmap.createScaledBitmap(photo, GRID_W + 1, GRID_H, true)
        var bits = 0L
        var index = 0
        var darkest = 255
        var lightest = 0
        for (y in 0 until GRID_H) {
            for (x in 0 until GRID_W + 1) {
                val value = luma(scaled.getPixel(x, y))
                if (value < darkest) darkest = value
                if (value > lightest) lightest = value
                if (x < GRID_W) {
                    val right = luma(scaled.getPixel(x + 1, y))
                    if (value > right) bits = bits or (1L shl index)
                    index++
                }
            }
        }
        if (scaled !== photo) scaled.recycle()
        return Fingerprint(bits, lightest - darkest)
    }

    /**
     * How alike two fingerprints are, 0..1: a difference of n bits is 1 - n/64. The two hashes are compared as whole
     * words, so the cost does not grow with the size of the catalogue.
     */
    fun similarity(a: Fingerprint, b: Fingerprint): Float =
        1f - (java.lang.Long.bitCount(a.bits xor b.bits) / BITS.toFloat())

    /**
     * The catalogue scored against one photo, best first, cut to [limit]. Each candidate carries its own similarity as
     * its confidence: the row asks for a confidence per candidate, and any other number would have no evidence behind
     * it.
     *
     * A photo with no contrast at all (a covered lens, a blank wall) is not a match to anything, so it returns nothing
     * rather than the whole catalogue at similarity 1.
     */
    fun rank(photo: Fingerprint, models: List<ModelRef>, limit: Int = 3): List<ModelCandidate> {
        if (photo.contrast < MIN_CONTRAST) return emptyList()
        return models
            .map { ref ->
                ModelCandidate(
                    modelId = ref.modelId,
                    name = ref.name,
                    confidence = similarity(photo, ref.fingerprint),
                    imageId = ref.imageId,
                    imageIsExactModel = ref.imageIsExactModel,
                )
            }
            .sortedWith(RANKING)
            .take(limit.coerceAtLeast(1))
    }

    /**
     * Confidence first, then two rules for the ties, because ties are normal here: two devices that share a shell
     * hash to the same bits, and a difference hash cannot separate them.
     *
     *  - an image the catalogue says is the exact model wins over one it marks as a near model, because the person is
     *    shown the picture and an exact picture is the truthful one to show;
     *  - otherwise the model id decides, so the order never depends on how the catalogue happens to be sorted. A list
     *    that reorders itself between two runs, for a photo that did not change, is a list nobody can trust.
     */
    private val RANKING: Comparator<ModelCandidate> = compareByDescending<ModelCandidate> { it.confidence }
        .thenByDescending { it.imageIsExactModel }
        .thenBy { it.modelId }

    private fun luma(pixel: Int): Int =
        (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000

    private const val GRID_W = 8
    private const val GRID_H = 8
    private const val BITS = GRID_W * GRID_H

    /**
     * Below this spread of luma the grid saw no shape to compare; 8 of 255 is the noise floor of a camera frame.
     * This build's number, not the spec's.
     */
    const val MIN_CONTRAST = 8

    /**
     * The similarity from which this build calls two images the same device: 0.8, which is 12 or fewer of the 64 bits
     * differing. Same framing shifts and exposure changes move a few bits; a different outline moves many. This build's
     * number, not the spec's - the spec states no threshold.
     */
    const val MATCH_BAND = 0.8f
}
