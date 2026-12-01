package com.mtolba.printerhubpro.printing

/**
 * Marker the reader puts in `pageSizes` for a page whose size it could not classify, so the
 * estimator can see that something was unknown instead of the page silently disappearing.
 */
const val UNKNOWN_PAGE_SIZE = "UNKNOWN"

/**
 * Pure helpers behind the document reader (spec §32). Kept free of Android so they can be tested on
 * the JVM: the reader itself only renders pages and hands the pixels here.
 */
object PageSizeClassifier {

    /** Standard sizes in PostScript points (1/72 inch), portrait orientation. */
    private val STANDARD = linkedMapOf(
        "A3" to (842 to 1191),
        "A4" to (595 to 842),
        "A5" to (420 to 595),
        "A6" to (298 to 420),
        "Letter" to (612 to 792),
        "Legal" to (612 to 1008),
        "Tabloid" to (792 to 1224),
        "B5" to (499 to 709)
    )

    /**
     * Names the page size, or null when the page does not match a standard size within [tolerancePt].
     * Null means "not one of the sizes I know", never a guess: the caller reports it as unknown.
     */
    fun classify(widthPt: Int, heightPt: Int, tolerancePt: Int = 8): String? {
        if (widthPt <= 0 || heightPt <= 0) return null
        val shortSide = minOf(widthPt, heightPt)
        val longSide = maxOf(widthPt, heightPt)
        return STANDARD.entries.firstOrNull { (_, dims) ->
            kotlin.math.abs(dims.first - shortSide) <= tolerancePt &&
                kotlin.math.abs(dims.second - longSide) <= tolerancePt
        }?.key
    }
}

object ColourSampleDetector {

    /**
     * True when any sampled pixel is clearly not grey. The threshold errs toward calling a page
     * coloured: a false "colour" only makes the warning appear, a false "grey" would hide that the
     * page will lose its colours.
     */
    fun isColour(argbPixels: IntArray, channelSpreadThreshold: Int = 12): Boolean {
        for (pixel in argbPixels) {
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha == 0) continue
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            if (max - min >= channelSpreadThreshold) return true
        }
        return false
    }
}

/**
 * 7e P1: what a structural probe can honestly conclude about a PDF's text layer.
 *
 * The bug this replaces: a raw scan for "/Font" in the first 8 MB. A PDF 1.5+ keeps font
 * dictionaries inside compressed object streams, so a document full of text scanned as "no fonts"
 * and the reader reported every page as image-only. A vector-only page has no fonts either and is not
 * a scan. So the probe answers three ways and the reader never claims "scanned".
 */
object TextLayerProbe {

    enum class TextLayer {
        /** Fonts were found: the document has a text layer, per page unknown. */
        FONTS_PRESENT,

        /** The whole file was read, with no fonts, no object streams and no encryption. */
        NO_TEXT_LAYER,

        /** The file could not be inspected far enough to say anything. */
        UNKNOWN
    }

    fun classify(
        readError: Boolean = false,
        hitByteCap: Boolean = false,
        foundFont: Boolean = false,
        foundObjectStream: Boolean = false,
        encrypted: Boolean = false
    ): TextLayer = when {
        readError -> TextLayer.UNKNOWN
        foundFont -> TextLayer.FONTS_PRESENT
        // Fonts inside compressed object streams are invisible to a byte scan.
        foundObjectStream -> TextLayer.UNKNOWN
        encrypted -> TextLayer.UNKNOWN
        // Stopped at the cap: the rest of the file was never looked at.
        hitByteCap -> TextLayer.UNKNOWN
        else -> TextLayer.NO_TEXT_LAYER
    }
}

/** 7e P1: colour can only be reported when every sampled page rendered. */
object ColourSampleAggregator {

    /**
     * @param perPage one entry per sampled page: true = colour found, false = grey, null = the page
     *   did not render, so nothing is known about it.
     */
    fun colourPages(perPage: List<Boolean?>, sampledPages: Int, totalPages: Int): Int? {
        if (sampledPages < totalPages) return null
        if (perPage.any { it == null }) return null
        return perPage.count { it == true }
    }
}
