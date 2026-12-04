package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * Spec 19.14 professional print options, built only from what the printer reported
 * (the comma lists the repository stores from the printer's own *-supported attributes).
 * Values are exactly as stored, in stored order, trimmed, blanks dropped. An option whose list is
 * empty is not returned: nothing is invented and nothing is defaulted.
 */
object ProfessionalPrintOptions {
    data class Stored(
        val paperSources: String = "",
        val paperSizes: String = "",
        val qualities: String = "",
        val colorModes: String = "",
        val duplexModes: String = "",
        val resolutions: String = "",
        val mediaTypes: String = ""
    )

    fun storedOf(p: PrinterDevice) = Stored(
        paperSources = p.supportedPaperSources,
        paperSizes = p.supportedPaperSizes,
        qualities = p.supportedQualities,
        colorModes = p.supportedColorModes,
        duplexModes = p.supportedDuplexModes,
        resolutions = p.supportedResolutions,
        mediaTypes = p.supportedMediaTypes
    )

    private fun values(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** key to label is a plain mapping; `reported` is true for every returned option. */
    fun options(s: Stored): List<Map<String, Any>> = listOf(
        Triple("paperSource", "Paper source", s.paperSources),
        Triple("paperSize", "Paper size", s.paperSizes),
        Triple("quality", "Print quality", s.qualities),
        Triple("colorMode", "Color mode", s.colorModes),
        Triple("duplex", "Two-sided", s.duplexModes),
        Triple("resolution", "Resolution", s.resolutions),
        Triple("mediaType", "Media type", s.mediaTypes)
    ).mapNotNull { (key, label, raw) ->
        val v = values(raw)
        if (v.isEmpty()) null else mapOf("key" to key, "label" to label, "values" to v, "reported" to true)
    }

    /** Unknown printer (null) or nothing reported: ok with an empty list, not an error. */
    fun response(printer: PrinterDevice?): Map<String, Any?> =
        mapOf("ok" to true, "options" to (printer?.let { options(storedOf(it)) } ?: emptyList()))
}
