package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality

/**
 * The settings the user chose for ONE job, as opposed to the printer's stored preset.
 *
 * Row 52.26 asked for this: the copy screen offers paper size, colour, duplex, paper type and quality, and a
 * screen that offers a choice the send path then drops is worse than not offering it. Each field here is
 * applied on top of the preset payload before the canonical plan is built, so the plan - and therefore the
 * attribute plan the printer receives - carries the user's choice rather than the preset's value.
 *
 * A null field means "this job did not choose it", and the preset's value stands. Nothing is defaulted here.
 */
data class PrintJobOverrides(
    val paperSize: PaperSize? = null,
    val colorMode: ColorMode? = null,
    val duplexMode: DuplexMode? = null,
    val quality: PrintQuality? = null,
    /** The UI's media-type token (Plain, Photo, Labels...). Blank or null means the preset's value stands. */
    val mediaType: String? = null
) {
    val isEmpty: Boolean
        get() = paperSize == null && colorMode == null && duplexMode == null &&
            quality == null && mediaType.isNullOrBlank()

    /** The payload this job actually asks for. The preset fills every field this job did not choose. */
    fun applyTo(payload: PrintPayload): PrintPayload {
        if (isEmpty) return payload
        return payload.copy(
            paperSize = paperSize ?: payload.paperSize,
            colorMode = colorMode ?: payload.colorMode,
            duplexMode = duplexMode ?: payload.duplexMode,
            quality = quality ?: payload.quality,
            mediaType = mediaType?.takeIf { it.isNotBlank() } ?: payload.mediaType
        )
    }
}
