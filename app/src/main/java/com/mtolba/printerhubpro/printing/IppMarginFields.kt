package com.mtolba.printerhubpro.printing

/**
 * 34.26: the margin fields one IPP job sends, and the paper size that has to travel with them.
 *
 * IPP does not allow the `media` keyword and `media-col` on the same request, so a job with a margin
 * carries its paper inside the collection as media-size, in millimetres. That makes the paper's
 * millimetres a precondition of sending a margin at all, and this object is the one place that decides
 * what the four edges are, what the paper is, and when the job must not be sent.
 *
 * One shape, one decision: a margin is set on all four edges or on none. [refusal] is the named reason
 * to refuse with when a margin is set and the paper's millimetres are not in the row - the engine words
 * the same case as MARGIN_NEEDS_MEDIA_SIZE, and this is the app's own answer to it, checked before the
 * engine sees the job so the person is told without a round trip.
 */
data class IppMarginFields(
    val marginTop: Int? = null,
    val marginBottom: Int? = null,
    val marginLeft: Int? = null,
    val marginRight: Int? = null,
    val mediaWidthMm: Int? = null,
    val mediaHeightMm: Int? = null,
    /** Non-empty when this job must not be sent: the reason, in the engine's own vocabulary. */
    val refusal: String = "",
    /**
     * What the engine said about a margin it had to move, when it moved one. On this door there is no
     * moment to ask - the system dialog hands us attributes and expects a job - so the sentence travels
     * with the job instead of being shown first, and it is empty when nothing moved.
     */
    val sentence: String = "",
    /** The edges the printer's own sets moved, in the order top, bottom, left, right. */
    val movedEdges: List<String> = emptyList()
) {
    val sendsMargins: Boolean get() = marginTop != null

    companion object {
        /**
         * [marginHundredthsOfMm] is the one number the app keeps for a margin, applied to all four
         * edges: the screen has a single control, so four equal values are exactly what the person
         * chose, not a per-edge decision nobody made.
         */
        fun of(
            marginHundredthsOfMm: Int?,
            paperSizeWire: String,
            paperSize: String,
            capabilitiesJson: String,
            /**
             * What the engine resolved the choice to, per edge, when the caller asked it. Empty means
             * the caller had no engine answer and the one number travels on all four edges - the case
             * of a printer that advertised nothing, where there is nothing to resolve against.
             */
            appliedEdges: Map<String, Int> = emptyMap(),
            sentence: String = "",
            movedEdges: List<String> = emptyList()
        ): IppMarginFields {
            if (marginHundredthsOfMm == null) return IppMarginFields()
            val value = marginHundredthsOfMm.coerceAtLeast(0)
            fun edge(name: String): Int = appliedEdges[name] ?: value
            val millimetres = ReportedMediaSizes.millimetres(capabilitiesJson, paperSizeWire, paperSize)
                ?: return IppMarginFields(
                    refusal = "MARGIN_NEEDS_MEDIA_SIZE: a margin was chosen but this printer never reported " +
                        "the size of the paper '$paperSizeWire' in millimetres, so the paper cannot travel " +
                        "inside media-col and the job was not sent."
                )
            return IppMarginFields(
                marginTop = edge(MarginValues.EDGE_TOP),
                marginBottom = edge(MarginValues.EDGE_BOTTOM),
                marginLeft = edge(MarginValues.EDGE_LEFT),
                marginRight = edge(MarginValues.EDGE_RIGHT),
                mediaWidthMm = millimetres.widthMm,
                mediaHeightMm = millimetres.heightMm,
                sentence = sentence,
                movedEdges = movedEdges
            )
        }
    }
}
